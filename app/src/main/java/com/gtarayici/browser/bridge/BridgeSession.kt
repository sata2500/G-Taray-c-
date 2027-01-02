package com.gtarayici.browser.bridge

import com.gtarayici.browser.bridge.BridgeProtocol.Message
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.ECPublicKey
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Telefonun, köprünün Android'e bağlı olmayan kısmına sunduğu yetenekler. */
interface BridgeHost {
    /** Hata ayıklama hizmetine açık bağlantı; yoksa yeniden kurmayı dener. Engelleyicidir. */
    fun adb(): AdbTransport

    /** Araca bildirilecek cihaz bilgisi (JSON). */
    fun hello(): String

    /** Kurulacak APK'yı geçici bir dosyada toplar. */
    fun apkSink(): ApkSink

    /** Ayrı ekranın PNG görüntüsü; ayrı ekran kapalıysa null. Engelleyicidir. */
    fun virtualShot(): ByteArray?

    /** Ayrı ekrandaki öğeler, `uiautomator dump` biçiminde. Engelleyicidir. */
    fun virtualTree(): ByteArray?

    /** Denenen ekrandaki odaklı yazı alanına yazar. Engelleyicidir; null: başardı, yoksa nedeni. */
    fun type(text: String): String?

    /** Kurulu paketin APK'sı. Engelleyicidir. */
    fun installedApk(packageName: String): File?

    /** Telefonun sahibine bildirim; gösterilemiyorsa false. */
    fun notify(text: String): Boolean

    /** Telefonun sahibine sorar; [onAnswer] yanıtla (vazgeçildiyse null) bir kez çağrılır. Dönen işlev soruyu geri çeker. */
    fun ask(text: String, options: List<String>, onAnswer: (String?) -> Unit): () -> Unit

    /** Ana ekranın görüntüsü alınırken köprünün kendi işaretleri gizlenir. Engelleyicidir. */
    fun capturing(on: Boolean) = Unit

    interface ApkSink {
        val size: Long
        fun write(data: ByteArray)

        /** Yazma biter; paketin adı ve telefonda zaten kurulu olup olmadığı. */
        fun finish(): Pair<String, Boolean>?

        /** Yazma biter; içindekine bakılmaz. */
        fun close()
        fun read(consumer: (ByteArray) -> Unit)
        fun discard()
    }
}

/**
 * Bir köprü oturumu: buluşma noktasında oda açar, araç katılınca [Listener.onAsk] ile izin ister, izin verilince aracın
 * adb isteklerini [policy]'den geçirip telefonun hata ayıklama hizmetine iletir. Kopmalarda gönderilmemiş çerçeveler
 * saklanır ve kaldığı yerden sürer. Bütün durum tek iş parçacığında ([loop]) değişir.
 */
class BridgeSession(private val server: String, private val policy: BridgePolicy, private val host: BridgeHost, private val listener: Listener) {
    interface Listener {
        /** Araç bağlandı; [accept] ile yanıtlanana dek hiçbir isteği çalışmaz. */
        fun onAsk(code: String)
        fun onConnection(online: Boolean)

        /** Aracın yaptığı iş (yalnızca telefondaki listede gösterilir). */
        fun onAction(text: String, allowed: Boolean)
        fun onEnd(reason: End)

        /** Aracın bir isteği çalışmaya başladı ya da hepsi bitti. */
        fun onWork(busy: Boolean) = Unit

        /** Beklenmedik hata; oturumu ya da yalnızca bir akışı bitirir. */
        fun onProblem(error: Exception) = Unit
    }

    enum class End { STOPPED, LOW_BATTERY, DENIED, TOOL_LEFT, ROOM_CLOSED, UNREACHABLE, ERROR }

    private val secret = BridgeProtocol.randomSecret()
    private val room = BridgeProtocol.roomOf(secret)
    private val token = BridgeProtocol.randomToken()
    private val pair = BridgeProtocol.newKeys()
    private val phoneKey = BridgeProtocol.encodePublic(pair.public as ECPublicKey)
    val link = BridgeProtocol.link(server, secret, phoneKey)

    private val loop = Executors.newSingleThreadScheduledExecutor { Thread(it, "kopru").apply { isDaemon = true } }
    private val workers = Executors.newCachedThreadPool { Thread(it, "kopru-is").apply { isDaemon = true } }

    private var keys: BridgeProtocol.Keys? = null
    private var hostKey: String? = null
    private var epoch = 0
    private var accepted = false
    private var ended = false
    private var socket: WebSocketClient? = null
    private var synced = false
    private var joined = false
    private var connecting = false
    private var failures = 0
    private var received = 0L
    private var sent = 0L
    private val unacked = ArrayDeque<Pair<Long, ByteArray>>()
    private val early = mutableListOf<Message>()
    private val streams = HashMap<Int, Stream>()
    private val listening = HashMap<Int, ServerSocket>()
    private var nextStream = 2
    private var busy = false

    fun start() = post { connect() }

    fun accept(allow: Boolean) = post {
        if (accepted || ended) return@post
        if (!allow) return@post finish(End.DENIED, "izin verilmedi")
        accepted = true
        send(BridgeProtocol.HELLO, 0, host.hello().toByteArray())
        early.forEach(::handle)
        early.clear()
    }

    /** Cihaz bilgisi değişti (ör. ayrı ekran açıldı). */
    fun refresh() = post { if (accepted) send(BridgeProtocol.HELLO, 0, host.hello().toByteArray()) }

    fun stop() = post { finish(End.STOPPED, "telefon köprüyü kapattı") }

    /** Pil, telefonun sahibinin seçtiği sınıra indi. */
    fun stopForBattery(level: Int) = post { finish(End.LOW_BATTERY, "telefonun pili %$level'e indi; sahibinin seçtiği sınırda köprü kapandı") }

    /** Ağ geri geldi: sıradaki deneme beklenmeden bağlanılır. */
    fun networkBack() = post {
        if (socket == null && !connecting) {
            failures = 0
            connect()
        }
    }

    private fun post(block: () -> Unit) {
        try {
            loop.execute {
                try {
                    if (!ended) block()
                    val now = streams.values.any { it !is Ask }
                    if (now != busy) {
                        busy = now
                        listener.onWork(now)
                    }
                } catch (e: Exception) {
                    listener.onProblem(e)
                    finish(End.ERROR, "telefonda beklenmedik hata: ${e.javaClass.simpleName}")
                }
            }
        } catch (_: RejectedExecutionException) {
            // Oturum kapanmış; geç gelen olay önemsiz.
        }
    }

    // --- buluşma noktası ---

    private fun connect() {
        if (connecting) return
        connecting = true
        val url = "$server/r/$room/phone?epoch=$epoch&have=$received${if (joined) "" else "&new=1"}"
        workers.execute {
            val result = runCatching { WebSocketClient.connect(url, mapOf("x-token" to token)) }
            post {
                connecting = false
                result.fold(::attach, ::retry)
            }
        }
    }

    private fun attach(ws: WebSocketClient) {
        socket = ws
        synced = false
        joined = true
        failures = 0
        ws.start(object : WebSocketClient.Listener {
            override fun onText(text: String) = post { if (socket === ws) control(ws, text) }
            override fun onBinary(data: ByteArray) = post { if (socket === ws) frame(ws, data) }
            override fun onClosed() = post {
                if (socket !== ws) return@post
                socket = null
                listener.onConnection(false)
                retry(null)
            }
        })
        listener.onConnection(true)
    }

    private fun retry(error: Throwable?) {
        val status = (error as? WebSocketClient.RefusedException)?.status
        if (status != null && status in 400..499 && status != 429) return finish(End.ROOM_CLOSED, "")
        if (!joined && failures >= 2) return finish(End.UNREACHABLE, "")
        val wait = minOf(1L shl minOf(failures, 4), 15)
        failures++
        loop.schedule({ post { if (socket == null) connect() } }, wait, TimeUnit.SECONDS)
    }

    /**
     * Sunucu yeniden başlamışsa kuyruklar kaybolmuştur: yeni anahtarla sıfırdan sayılır, yarım kalan komutlar kapanır.
     * Yalnızca ileri giden dönem kabul edilir; aynı anahtar ve sıra ikinci kez kullanılmaz.
     */
    private fun renew(next: Int) {
        epoch = next
        received = 0
        sent = 0
        unacked.clear()
        early.clear()
        streams.values.toList().also { streams.clear() }.forEach { it.kill() }
        keys = hostKey?.let { BridgeProtocol.deriveKeys(pair.private, it, phoneKey, secret, epoch) }
    }

    private fun control(ws: WebSocketClient, text: String) {
        FIELD_EPOCH.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > epoch }?.let(::renew)
        val have = FIELD_HAVE.find(text)?.groupValues?.get(1)?.toLongOrNull()
        if (have != null) {
            while ((unacked.firstOrNull()?.first ?: Long.MAX_VALUE) <= have) unacked.removeFirst()
            if (!synced) {
                synced = true
                unacked.forEach { transmit(ws, it.second) }
            }
        }
        val host = FIELD_HOST.find(text)?.groupValues?.get(1)
        if (host != null && hostKey == null) {
            hostKey = host
            keys = BridgeProtocol.deriveKeys(pair.private, host, phoneKey, secret, epoch)
            listener.onAsk(BridgeProtocol.shortCode(host))
        }
    }

    private fun frame(ws: WebSocketClient, data: ByteArray) {
        val seq = BridgeProtocol.sequenceOf(data)
        if (seq <= received) return
        val message = Message.decode(BridgeProtocol.open(checkNotNull(keys).toPhone, received + 1, data))
        received++
        runCatching { ws.send("{\"ack\":$received}") }
        if (!accepted && message.type != BridgeProtocol.BYE) {
            if (early.size < 100) early += message
        } else {
            handle(message)
        }
    }

    private fun send(type: Int, stream: Int, payload: ByteArray = ByteArray(0)) {
        val k = keys ?: return
        val frame = BridgeProtocol.seal(k.toHost, ++sent, Message(type, stream, payload).encode())
        unacked += sent to frame
        socket?.takeIf { synced }?.let { transmit(it, frame) }
    }

    private fun transmit(ws: WebSocketClient, frame: ByteArray) {
        // Yazılamazsa bağlantı kopmuştur; çerçeve unacked'da kalır ve yeniden bağlanınca gider.
        runCatching { ws.send(frame) }.onFailure { ws.close() }
    }

    private fun finish(reason: End, message: String) {
        if (ended) return
        if (message.isNotEmpty()) {
            send(BridgeProtocol.BYE, 0, message.toByteArray())
        }
        ended = true
        streams.values.forEach { it.kill() }
        streams.clear()
        listening.values.forEach { runCatching { it.close() } }
        val ws = socket
        if (message.isEmpty() || ws == null) {
            ws?.close()
        } else {
            // Sunucu "bye" gelince odayı hemen kapatır: araç nedeni bildiren son iletiyi önce alabilsin.
            thread(name = "kopru-kapanis", isDaemon = true) {
                Thread.sleep(BYE_WAIT)
                runCatching { ws.send("{\"bye\":true}") }
                ws.close()
            }
        }
        listener.onEnd(reason)
        loop.shutdown()
        workers.shutdown()
    }

    // --- akışlar ---

    /** Aracın gördüğü tek bir adb akışı. */
    private abstract inner class Stream(val id: Int) {
        val sender = BridgeSender { send(BridgeProtocol.DATA, id, it) }
        abstract fun input(data: ByteArray)
        abstract fun kill()
        fun credit(bytes: Int) = send(BridgeProtocol.CREDIT, id, BridgeProtocol.int(bytes))
        fun okay() = send(BridgeProtocol.OKAY, id)

        /** Gönderilecekler bitince kapatır. */
        fun end(reason: String = "") = sender.write(ByteArray(0)) { if (streams.remove(id) != null) send(BridgeProtocol.CLOSE, id, reason.toByteArray()) }
    }

    private fun handle(m: Message) {
        val stream = streams[m.stream]
        when (m.type) {
            BridgeProtocol.OPEN -> open(m.stream, m.text.trimEnd('\u0000'))
            BridgeProtocol.OKAY -> (stream as? Reverse)?.start()
            BridgeProtocol.DATA -> if (stream != null) input(stream, m.payload)
            BridgeProtocol.CREDIT -> if (m.payload.size == 4) stream?.sender?.grant(ByteBuffer.wrap(m.payload).getInt())
            BridgeProtocol.CLOSE -> streams.remove(m.stream)?.kill()
            BridgeProtocol.LISTEN -> listen(m.stream, m.text)
            BridgeProtocol.BYE -> finish(End.TOOL_LEFT, "")
        }
    }

    /** Tek bir akıştaki hata (ör. kurulum dosyası diske sığmadı) oturumun tamamını bitirmesin. */
    private fun input(stream: Stream, data: ByteArray) = try {
        stream.input(data)
    } catch (e: Exception) {
        listener.onProblem(e)
        streams.remove(stream.id)
        stream.kill()
        send(BridgeProtocol.CLOSE, stream.id, "telefonda hata: ${e.javaClass.simpleName}".toByteArray())
    }

    private fun open(id: Int, service: String) {
        if (id % 2 == 0 || id in streams || streams.size > 200) return send(BridgeProtocol.CLOSE, id, "akış".toByteArray())
        val action = policy.decide(service)
        listener.onAction(describe(service), action !is BridgeAction.Deny)
        when (action) {
            is BridgeAction.Deny -> deny(id, service, action.reason)
            is BridgeAction.Run -> {
                val run = { if (CAPTURE.containsMatchIn(action.service)) capture(id, action.service) else forward(id, action.service) }
                if (action.screen) whenVisible(id, service, run) else run()
            }
            is BridgeAction.Tree -> {
                val run = { fromOwnScreen(id, service) { host.virtualTree() } }
                if (action.screen) whenVisible(id, service, run) else run()
            }
            is BridgeAction.Text -> {
                val run = { write(id, service, action.text) }
                if (action.screen) whenVisible(id, service, run) else run()
            }
            is BridgeAction.Notify -> if (host.notify(action.text)) reply(id, service, ByteArray(0), ByteArray(0), 0) else deny(id, service, "G-Tarayıcı'nın bildirim izni kapalı")
            is BridgeAction.Ask -> streams[id] = Ask(id).also {
                it.okay()
                it.start(action)
            }
            is BridgeAction.Index -> workers.execute {
                val index = runCatching { host.installedApk(action.packageName)?.let(ApkPatch::index) }.getOrNull()
                post { if (index == null) deny(id, service, "${action.packageName} kurulu değil ya da okunamıyor") else reply(id, service, index, ByteArray(0), 0) }
            }
            is BridgeAction.Logcat -> output("shell:pidof ${BridgePolicy.quote(action.packageName)}") { text ->
                val pid = text.trim().substringBefore(' ').toIntOrNull()
                if (pid == null) {
                    deny(id, service, "${action.packageName} çalışmıyor")
                } else {
                    forward(id, SHELL_PREFIX.find(service)!!.value + (listOf("logcat", "--pid=$pid") + action.options).joinToString(" ", transform = BridgePolicy::quote))
                }
            }
            is BridgeAction.Install -> streams[id] = Install(id, action).also { it.okay() }
            BridgeAction.VirtualShot -> fromOwnScreen(id, service) { host.virtualShot() }
            BridgeAction.VirtualTree -> fromOwnScreen(id, service) { host.virtualTree() }
        }
    }

    /** Köprünün kenar ışığı görüntüye girmesin. */
    private fun capture(id: Int, service: String) = workers.execute {
        runCatching { host.capturing(true) }
        post { forward(id, service) { runCatching { workers.execute { runCatching { host.capturing(false) } } } } }
    }

    private fun write(id: Int, service: String, text: String) = workers.execute {
        val problem = runCatching { host.type(text) }.getOrElse { "yazılamadı" }
        post { if (problem == null) reply(id, service, ByteArray(0), ByteArray(0), 0) else deny(id, service, problem) }
    }

    private fun fromOwnScreen(id: Int, service: String, block: () -> ByteArray?) = workers.execute {
        val data = runCatching(block).getOrNull()
        post { if (data == null) deny(id, service, "ekranda uygulama yok; ilk kez açılmadıysa telefon hata ayıklamayı yeniden başlatmış olabilir, uygulamayı yeniden açın") else reply(id, service, data, ByteArray(0), 0) }
    }

    private fun whenVisible(id: Int, service: String, block: () -> Unit) = output(BridgePolicy.SCREEN_QUERY) { text ->
        if (policy.mayTouch(text)) block() else deny(id, service, "Ekranda izinli bir uygulama yok; önce am start ile açın.")
    }

    /** Reddi aracın görebileceği biçimde bildirir: kabuk komutunda hata çıktısı ve 126 çıkış kodu. */
    private fun deny(id: Int, service: String, reason: String) = reply(id, service, ByteArray(0), "köprü: $reason\n".toByteArray(), 126)

    private fun reply(id: Int, service: String, out: ByteArray, error: ByteArray, code: Int) {
        val prefix = SHELL_PREFIX.find(service)?.value
        if (prefix == null && !service.startsWith("abb") && (code != 0 || !service.startsWith("gt:"))) return send(BridgeProtocol.CLOSE, id, error)
        val stream = object : Stream(id) {
            override fun input(data: ByteArray) = credit(data.size)
            override fun kill() = Unit
        }
        streams[id] = stream
        stream.okay()
        if (prefix != null && prefix.startsWith("shell,") && "v2" in prefix) {
            out.asList().chunked(BridgeProtocol.CHUNK).forEach { stream.sender.write(shellPacket(1, it.toByteArray())) }
            if (error.isNotEmpty()) stream.sender.write(shellPacket(2, error))
            stream.sender.write(shellPacket(3, byteArrayOf(code.toByte())))
        } else {
            stream.sender.write(out + error)
        }
        stream.end()
    }

    private fun shellPacket(kind: Int, data: ByteArray) =
        ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN).put(kind.toByte()).putInt(data.size).put(data).array()

    private fun forward(id: Int, service: String, onEnd: () -> Unit = {}) {
        val stream = Forward(id, onEnd)
        streams[id] = stream
        withAdb(id) { adb -> stream.pipe = adb.open(service, stream) }
    }

    /** Bağlantı kopmuşsa yeniden kurulması saniyeler sürebilir; döngü beklemesin. */
    private fun withAdb(id: Int, block: (AdbTransport) -> Unit) = workers.execute {
        val adb = runCatching { host.adb() }
        post {
            if (id !in streams) return@post
            adb.fold(block) {
                streams.remove(id)?.kill()
                send(BridgeProtocol.CLOSE, id, "telefonun hata ayıklama hizmetine ulaşılamıyor (Wi‑Fi ya da kablosuz hata ayıklama kapanmış olabilir)".toByteArray())
            }
        }
    }

    private inner class Forward(id: Int, private val onEnd: () -> Unit) : Stream(id), AdbPipeListener {
        var pipe: AdbPipe? = null
        override fun input(data: ByteArray) {
            pipe?.write(data) { post { if (id in streams) credit(data.size) } }
        }
        override fun kill() {
            pipe?.close()
            onEnd()
        }
        override fun onOpen() = post { if (id in streams) okay() }
        override fun onData(data: ByteArray, ack: () -> Unit) = post { sender.write(data, ack) }
        override fun onClose() {
            onEnd()
            post { end() }
        }
    }

    /** Yanıt gelene dek açık kalan soru; araç vazgeçerse (akışı kapatırsa) bildirim de kalkar. */
    private inner class Ask(id: Int) : Stream(id) {
        private var withdraw: (() -> Unit)? = null

        fun start(action: BridgeAction.Ask) {
            withdraw = host.ask(action.text, action.options) { answer ->
                post {
                    if (streams[id] !== this) return@post
                    withdraw = null
                    if (answer != null) sender.write(answer.toByteArray())
                    end(if (answer == null) "yerine yeni bir soru soruldu" else "")
                }
            }
        }

        override fun input(data: ByteArray) = credit(data.size)
        override fun kill() {
            withdraw?.invoke()
        }
    }

    /** Aracın yolladığı APK: önce tamamı alınır, paketi denetlenir, sonra telefona kurdurulur. */
    private inner class Install(id: Int, private val action: BridgeAction.Install) : Stream(id) {
        private var sink = host.apkSink()
        private var left = action.size
        private var pipe: AdbPipe? = null

        override fun input(data: ByteArray) {
            if (left <= 0) return
            val part = if (data.size > left) data.copyOf(left.toInt()) else data
            sink.write(part)
            left -= part.size
            credit(data.size)
            if (left == 0L) workers.execute { check() }
        }

        private fun check() {
            if (action.base != null) {
                val whole = runCatching { patched(checkNotNull(action.base)) }.getOrNull() ?: return post { say("Failure [köprü: fark uygulanamadı]\n") }
                sink = whole
            }
            val found = runCatching { sink.finish() }.getOrNull()
            val name = found?.first
            if (name == null || !policy.mayInstall(name, found.second)) {
                sink.discard()
                val why = if (name == null) "APK okunamadı" else "$name bu izinle kurulamaz (izinli: ${policy.allowedApps.joinToString().ifEmpty { "telefonda olmayan uygulamalar" }})"
                return post { listener.onAction("kurulum: ${name ?: "?"}", false); say("Failure [köprü: $why]\n") }
            }
            val adb = runCatching { host.adb() }.getOrElse { sink.discard(); return post { say("Failure [köprü: hata ayıklama hizmetine ulaşılamıyor]\n") } }
            val answer = ByteArrayOutputStream()
            val command = "exec:cmd package install ${action.options.joinToString(" ")} -S ${sink.size}"
            pipe = adb.open(command, object : AdbPipeListener {
                override fun onOpen() {
                    workers.execute {
                        runCatching { sink.read { part -> pipe?.write(part) } }
                    }
                }
                override fun onData(data: ByteArray, ack: () -> Unit) {
                    answer.write(data)
                    ack()
                }
                override fun onClose() {
                    sink.discard()
                    val text = answer.toString("UTF-8")
                    post {
                        val ok = "Success" in text
                        if (ok) policy.installed(name)
                        listener.onAction("kurulum: $name", ok)
                        say(text.ifEmpty { "Failure [kurulum yanıt vermedi]\n" })
                    }
                }
            })
        }

        /** Farkı kurulu APK ile birleştirir; sonuç imza denetiminden geçemezse telefon kurmaz. */
        private fun patched(base: String): BridgeHost.ApkSink {
            val patch = sink
            val whole = host.apkSink()
            try {
                val old = checkNotNull(host.installedApk(base))
                patch.close()
                ApkPatch.Applier(old, whole::write).use { applier ->
                    patch.read(applier::feed)
                    applier.finish()
                }
                return whole
            } catch (e: Exception) {
                whole.discard()
                throw e
            } finally {
                patch.discard()
            }
        }

        private fun say(text: String) {
            if (id !in streams) return
            sender.write(text.toByteArray())
            end()
        }

        override fun kill() {
            pipe?.close()
            sink.discard()
        }
    }

    /** Telefonun kendi kısa sorusu; yanıtı [then]'e verir. */
    private fun output(service: String, then: (String) -> Unit) = workers.execute {
        val answer = runCatching { host.adb().read(service) }.getOrDefault(ByteArray(0))
        post { then(String(answer, Charsets.UTF_8)) }
    }

    // --- adb reverse: telefondaki bağlantı noktası aracın bilgisayarına açılır ---

    private fun listen(id: Int, port: String) {
        if (port.isEmpty()) {
            listening.values.forEach { runCatching { it.close() } }
            return listening.clear()
        }
        val number = port.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return send(BridgeProtocol.LISTENING, id, "bağlantı noktası 1024-65535 olmalı".toByteArray())
        if (number in listening) return send(BridgeProtocol.LISTENING, id)
        val server = try {
            ServerSocket(number, 50, AdbClient.loopback())
        } catch (e: IOException) {
            return send(BridgeProtocol.LISTENING, id, "bağlantı noktası kullanımda".toByteArray())
        }
        listening[number] = server
        listener.onAction("reverse tcp:$number", true)
        thread(name = "kopru-reverse", isDaemon = true) {
            runCatching {
                while (true) {
                    val client = server.accept()
                    post {
                        val stream = Reverse(nextStream, client)
                        nextStream += 2
                        streams[stream.id] = stream
                        send(BridgeProtocol.OPEN, stream.id, port.toByteArray())
                    }
                }
            }
        }
        send(BridgeProtocol.LISTENING, id)
    }

    private inner class Reverse(id: Int, private val client: Socket) : Stream(id) {
        private val writer = Executors.newSingleThreadExecutor { Thread(it, "kopru-reverse-yaz").apply { isDaemon = true } }

        fun start() = thread(name = "kopru-reverse-oku", isDaemon = true) {
            runCatching {
                val buffer = ByteArray(64 * 1024)
                val input = client.getInputStream()
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    val sent = java.util.concurrent.CountDownLatch(1)
                    val part = buffer.copyOf(n)
                    post { sender.write(part) { sent.countDown() } }
                    while (!sent.await(5, TimeUnit.SECONDS)) if (ended || client.isClosed) return@runCatching
                }
            }
            post { end() }
        }.let { }

        override fun input(data: ByteArray) = writer.execute {
            runCatching { client.getOutputStream().write(data) }
                .onSuccess { post { if (id in streams) credit(data.size) } }
                .onFailure { post { end() } }
        }

        override fun kill() {
            writer.execute { runCatching { client.close() } }
            writer.shutdown()
        }
    }

    private companion object {
        const val BYE_WAIT = 1_500L
        val FIELD_HAVE = Regex("\"have\"\\s*:\\s*(\\d+)")
        val FIELD_EPOCH = Regex("\"epoch\"\\s*:\\s*(\\d{1,9})")
        val FIELD_HOST = Regex("\"host\"\\s*:\\s*\"([A-Za-z0-9_-]{80,100})\"")
        val CAPTURE = Regex("""\bscreen(cap|record)\b""")
        val SHELL_PREFIX = Regex("^(shell(,[^:]*)?|exec):")

        fun describe(service: String): String = when (service.substringBefore(':', "").let { if (it == "gt") service.split(':')[1] else "" }) {
            "tree" -> "ekrandaki yazılar okundu"
            "text" -> "yazı yazıldı"
            "notify" -> "size bildirim yolladı"
            "ask" -> "size soru sordu"
            "index" -> "kurulu sürüme bakıldı: ${service.substringAfterLast(':')}"
            "patch" -> "değişen kısım alınıyor: ${service.split(':').getOrElse(2) { "" }}"
            else -> command(service)
        }

        private fun command(service: String) = service.replace('\u0000', ' ').replace(SHELL_PREFIX, "").replace(Regex("\\s+"), " ").trim().ifEmpty { "kabuk" }.take(200)
    }
}

/** Kısa bir komutun bütün çıktısı. Engelleyicidir. */
fun AdbTransport.read(service: String, limit: Int = 4 * 1024 * 1024, seconds: Long = 20): ByteArray {
    val out = ByteArrayOutputStream()
    val done = java.util.concurrent.CountDownLatch(1)
    val pipe = open(service, object : AdbPipeListener {
        override fun onData(data: ByteArray, ack: () -> Unit) {
            if (out.size() + data.size <= limit) out.write(data)
            ack()
        }
        override fun onClose() = done.countDown()
    })
    if (!done.await(seconds, TimeUnit.SECONDS)) pipe.close()
    return out.toByteArray()
}
