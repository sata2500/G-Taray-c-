package com.gtarayici.browser.bridge

/** Bağlanan araç telefonda neye dokunabilir. */
enum class BridgeScope {
    /** Yalnızca G-Tarayıcı'nın deneme sürümü. */
    DEBUG_APP,

    /** Kullanıcının seçtikleri ve bu oturumda aracın kendi kurduğu (önceden telefonda olmayan) uygulamalar. */
    CHOSEN_APPS,

    /** Telefonun tamamı: hiçbir komut süzülmez. */
    WHOLE_PHONE,
}

/**
 * Aracın istediği adb hizmetinin karşılığı. Dar kapsamda komut metni telefona olduğu gibi geçmez: ayrıştırılır, yalnızca
 * tanınan komutlar yeniden (her sözcüğü tırnaklanarak) yazılır; böylece araya başka komut sokulamaz.
 */
sealed interface BridgeAction {
    /** [service] çalıştırılır. [screen] ise önce ekranda izinli bir uygulamanın durduğu denetlenir. */
    data class Run(val service: String, val screen: Boolean = false) : BridgeAction

    /** Gelen [size] baytlık APK önce tarayıcıya alınır, paketi denetlenir, sonra kurulur. */
    data class Install(
        val size: Long,
        val options: List<String>,
        /** Doluysa gelen veri APK değil, bu paketin kurulu APK'sına uygulanacak farktır (bkz. ApkPatch). */
        val base: String? = null,
    ) : BridgeAction

    /** [packageName] uygulamasının günlüğü; işlem numarası çalıştırılırken bulunur. */
    data class Logcat(val packageName: String, val options: List<String>) : BridgeAction

    /** Ayrı ekranın görüntüsü (bkz. VirtualScreen). */
    data object VirtualShot : BridgeAction

    /** Ayrı ekrandaki öğelerin listesi; `uiautomator dump` hep ana ekranı okur, yani kullanıcının o an baktığını. */
    data object VirtualTree : BridgeAction

    /** Denenen ekrandaki öğeler; ayrı ekran yoksa ana ekranınki ([screen] ise önce öndeki uygulama denetlenir). */
    data class Tree(val screen: Boolean) : BridgeAction

    /** Odaktaki yazı alanına yazar; `input text` Türkçe harf ve emoji yazamaz. */
    data class Text(val text: String, val screen: Boolean) : BridgeAction

    /** Kurulu APK'nın içindekiler: araç yeni sürümün yalnızca değişen kısmını yollar ([Install.base]). */
    data class Index(val packageName: String) : BridgeAction

    /** Telefonun sahibine bildirim. */
    data class Notify(val text: String) : BridgeAction

    /** Telefonun sahibine soru; yanıt gelene dek akış açık kalır. */
    data class Ask(val text: String, val options: List<String>) : BridgeAction

    data class Deny(val reason: String) : BridgeAction
}

class BridgePolicy(
    val scope: BridgeScope,
    chosen: Set<String>,
    /** Ayrı ekran açıksa onun numarası: dokunma, açma ve ekran görüntüsü oraya yönlendirilir. */
    private val display: () -> Int? = { null },
) {
    private val apps = java.util.concurrent.CopyOnWriteArraySet<String>()

    init {
        apps += if (scope == BridgeScope.DEBUG_APP) setOf(DEBUG_APP) else chosen
    }

    val allowedApps: Set<String> get() = apps.toSet()

    /** Kurulum bitince; bundan sonra araç bu uygulamayı kullanabilir. */
    fun installed(packageName: String) {
        apps += packageName
    }

    fun mayInstall(packageName: String, alreadyOnPhone: Boolean): Boolean = when (scope) {
        BridgeScope.DEBUG_APP -> packageName == DEBUG_APP
        BridgeScope.CHOSEN_APPS -> packageName != OWN_APP && (packageName in apps || !alreadyOnPhone)
        BridgeScope.WHOLE_PHONE -> true
    }

    /**
     * [SCREEN_QUERY] çıktısına göre ekranda izinli bir uygulama (ya da onun izin penceresi) mı var. Bildirim gölgesi ve
     * kilit ekranı uygulamanın üstünde açılır; onlar odaktayken de dokunulmaz.
     */
    fun mayTouch(screen: String): Boolean {
        val resumed = screen.lineSequence().firstOrNull { "topResumedActivity" in it } ?: return false
        val component = COMPONENT.find(resumed)?.value ?: return false
        if (component.substringBefore('/') !in apps && !PERMISSION_DIALOG.matches(component)) return false
        val focus = screen.lineSequence().firstOrNull { "mCurrentFocus" in it } ?: return false
        val window = COMPONENT.find(focus)?.value ?: return SYSTEM_WINDOWS.none { it in focus }
        return window.substringBefore('/') in apps || PERMISSION_DIALOG.matches(window)
    }

    fun decide(service: String): BridgeAction {
        if (service.startsWith(OWN)) return own(service.removePrefix(OWN))
        val parsed = parse(service)
        display()?.let { id ->
            if (parsed != null) redirect(parsed, id)?.let { return it } else if (reachesMainScreen(service)) return BridgeAction.Deny(OWN_SCREEN_HELP)
        }
        if (scope == BridgeScope.WHOLE_PHONE) return BridgeAction.Run(service)
        if (parsed == null) return BridgeAction.Deny("Bu bağlantı yalnızca izin verilen uygulamalarla sınırlı; bu istek desteklenmiyor. $HELP")
        return restricted(parsed)
    }

    /** Hata ayıklama hizmetinde olmayan, köprünün kendi istekleri. */
    private fun own(request: String): BridgeAction {
        val (name, rest) = request.substringBefore(':') to request.substringAfter(':', "")
        // Ayrı ekranda yalnızca aracın açtığı uygulama bulunur; ana ekranda önce ne göründüğüne bakılır.
        val guarded = scope != BridgeScope.WHOLE_PHONE && display() == null
        return when (name) {
            "tree" -> BridgeAction.Tree(guarded)
            "text" -> BridgeAction.Text(rest, guarded)
            // Ekrana ve uygulamalara dokunmazlar; her kapsamda kullanılabilir.
            "notify" -> message(rest).let { if (it.isEmpty()) BridgeAction.Deny("bildirim boş") else BridgeAction.Notify(it) }
            "ask" -> {
                val parts = rest.split('\t').map { message(it) }
                val options = parts.drop(1).filter { it.isNotEmpty() }.map { it.take(MAX_OPTION) }.distinct()
                when {
                    parts[0].isEmpty() -> BridgeAction.Deny("soru boş")
                    options.size > 3 -> BridgeAction.Deny("en çok üç seçenek olabilir")
                    else -> BridgeAction.Ask(parts[0], options)
                }
            }
            "index" -> if (PACKAGE.matches(rest) && (scope == BridgeScope.WHOLE_PHONE || rest in apps)) BridgeAction.Index(rest) else needApp()
            "patch" -> {
                val base = rest.substringBefore(':')
                val words = rest.substringAfter(':', "").split(' ').filter(String::isNotEmpty)
                if (!PACKAGE.matches(base) || (scope != BridgeScope.WHOLE_PHONE && base !in apps)) return needApp()
                when (val action = install(words)) {
                    is BridgeAction.Install -> action.copy(base = base)
                    else -> action
                }
            }
            else -> BridgeAction.Deny("bilinmeyen köprü isteği: $name")
        }
    }

    /** Bildirimde gösterilecek yazı: denetim karakterleri ayıklanır, boyu sınırlanır. */
    private fun message(text: String) = text.filter { it == '\n' || (!it.isISOControl() && it.category != CharCategory.FORMAT) }.trim().take(MAX_MESSAGE)

    private class Parsed(val prefix: String, val words: List<String>) {
        fun run(words: List<String> = this.words, screen: Boolean = false) = BridgeAction.Run(prefix + words.joinToString(" ", transform = ::quote), screen)
    }

    private fun parse(service: String): Parsed? {
        if (service.startsWith("abb_exec:") || service.startsWith("abb:")) {
            val words = service.substringAfter(':').trimEnd('\u0000').split('\u0000')
            return Parsed("exec:", listOf("cmd") + words)
        }
        val prefix = SHELL.find(service)?.value ?: return null
        val command = service.removePrefix(prefix).trimEnd('\u0000')
            .replace(LOGCAT_PREFIX, "") // `adb logcat` böyle yollar
        return Parsed(prefix, words(command) ?: return null)
    }

    private fun redirect(p: Parsed, id: Int): BridgeAction? {
        val w = p.words
        return when {
            w.firstOrNull() == "screencap" -> when {
                w.drop(1).all { it == "-p" } -> BridgeAction.VirtualShot
                "-d" in w -> null
                else -> BridgeAction.Deny(OWN_SCREEN_HELP)
            }
            w.firstOrNull() == "uiautomator" -> if (w.getOrNull(1) == "dump" && w.drop(2).all { it == "--compressed" || it == "/dev/tty" }) BridgeAction.VirtualTree else BridgeAction.Deny(OWN_SCREEN_HELP)
            w.firstOrNull() == "monkey" -> BridgeAction.Deny(OWN_SCREEN_HELP)
            w.firstOrNull() == "input" && "-d" !in w -> {
                val source = if (w.getOrNull(1) in INPUT_SOURCES) 2 else 1
                screenOrDeny(p.run(w.take(source) + listOf("-d", "$id") + w.drop(source)), w)
            }
            isStart(w) && "--display" !in w -> {
                val at = w.indexOfFirst { it.startsWith("start") } + 1
                val moved = p.run(w.take(at) + listOf("--display", "$id", NOT_IN_RECENTS) + w.drop(at))
                if (scope == BridgeScope.WHOLE_PHONE) moved else checkStart(w, moved)
            }
            else -> null
        }
    }

    /** Yönlendirilemeyen birleşik komut (`a; b`, `$(…)`), ekran numarası verilmemiş bir dokunma ya da açma içeriyor mu. */
    private fun reachesMainScreen(service: String) = SCREEN_COMMAND.findAll(service.substringAfter(':')).any { m ->
        val options = m.groupValues[2].split(' ')
        "--display" !in options && ("-d" !in options || m.groupValues[1].let { it != "input" && it != "screencap" })
    }

    // Ayrı ekranda yalnızca aracın açtığı uygulama bulunur; öndeki uygulama denetimi ana ekran içindir.
    private fun screenOrDeny(run: BridgeAction.Run, words: List<String>) = if (scope == BridgeScope.WHOLE_PHONE || validInput(words)) run else denyInput()

    private fun isStart(w: List<String>) = (w.size > 1 && w[0] == "am" && w[1] in START) || (w.size > 2 && w[0] == "cmd" && w[1] == "activity" && w[2] in START)

    private fun restricted(p: Parsed): BridgeAction {
        val w = p.words
        val rest = w.drop(1)
        return when (w.firstOrNull()) {
            null -> BridgeAction.Deny("Etkileşimli kabuk bu izinde yok. $HELP")
            "true", "echo", "sleep" -> p.run()
            "getprop" -> if (rest.size == 1 && PROPERTY.matches(rest[0])) p.run() else BridgeAction.Deny("Yalnızca ro.build.* ve ro.product.* okunabilir.")
            "wm" -> if (rest == listOf("size") || rest == listOf("density")) p.run() else BridgeAction.Deny("Ekran ayarı değiştirilemez.")
            "pidof" -> forApp(p, rest.lastOrNull())
            "screencap" -> if (rest.all { it == "-p" }) p.run(screen = true) else BridgeAction.Deny("Ekran görüntüsünü dosyaya değil çıktıya alın: exec-out screencap -p")
            "uiautomator" -> if (rest.firstOrNull() == "dump" && rest.drop(1).all { it == "--compressed" || it == "/dev/tty" }) {
                p.run(screen = true)
            } else {
                BridgeAction.Deny("Kullanım: exec-out uiautomator dump /dev/tty")
            }
            "input" -> if (validInput(w)) p.run(screen = true) else denyInput()
            "monkey" -> if (rest.size == 5 && rest[0] == "-p" && rest.drop(2) == listOf("-c", "android.intent.category.LAUNCHER", "1")) forApp(p, rest[1]) else unknown(w)
            "run-as" -> forApp(p, rest.firstOrNull())
            "logcat" -> logcat(rest)
            "dumpsys" -> if (rest.size >= 2 && rest[0] in DUMPS) forApp(p, rest.drop(1).firstOrNull { !it.startsWith("-") }) else BridgeAction.Deny("Kullanım: dumpsys ${DUMPS.joinToString("|")} PAKET")
            "am" -> activity(p, rest)
            "pm" -> packages(p, rest)
            "cmd" -> when (rest.firstOrNull()) {
                "package" -> packages(p, rest.drop(1))
                "activity" -> activity(p, rest.drop(1))
                else -> unknown(w)
            }
            else -> unknown(w)
        }
    }

    private fun activity(p: Parsed, w: List<String>): BridgeAction = when (w.firstOrNull()) {
        in START, "broadcast", "start-foreground-service", "startservice", "start-service" -> checkStart(p.words, p.run())
        "force-stop", "kill", "crash", "stop-app" -> forApp(p, w.drop(1).lastOrNull())
        "instrument" -> forApp(p, w.lastOrNull()?.substringBefore('/'))
        else -> unknown(p.words)
    }

    /** Hedefi açıkça izinli bir uygulama olmalı (`-n paket/ekran` ya da `-p paket`); başka uygulamaya niyet yollanamaz. */
    private fun checkStart(w: List<String>, run: BridgeAction.Run): BridgeAction {
        val at = w.indexOfFirst { it in START || it == "broadcast" || it.endsWith("service") } + 1
        var target: String? = null
        var i = at
        while (i < w.size) {
            when (val o = w[i]) {
                "-n", "-p" -> {
                    val app = w.getOrNull(++i)?.substringBefore('/')
                    if (target != null && target != app) return needApp()
                    target = app
                }
                in START_VALUES -> i++
                in START_EXTRAS -> i += 2
                in START_FLAGS -> Unit
                else -> return BridgeAction.Deny("am seçeneği desteklenmiyor: $o")
            }
            i++
        }
        return if (target in apps) run else needApp()
    }

    private fun packages(p: Parsed, w: List<String>): BridgeAction = when (w.firstOrNull()) {
        "install" -> install(w.drop(1))
        "clear", "uninstall", "path", "dump", "resolve-activity" -> forApp(p, w.drop(1).lastOrNull())
        "grant", "revoke" -> if (w.size == 3) forApp(p, w[1]) else needApp()
        "list" -> if (w.getOrNull(1) == "packages" && w.size == 3) forApp(p, w[2]) else needApp()
        else -> unknown(p.words)
    }

    private fun install(w: List<String>): BridgeAction {
        val at = w.indexOf("-S")
        val size = w.getOrNull(at + 1)?.toLongOrNull()?.takeIf { at >= 0 && it in 1..MAX_APK } ?: return BridgeAction.Deny("Kullanım: adb install uygulama.apk")
        val options = w.filterIndexed { i, _ -> i != at && i != at + 1 }
        if (options.any { it !in INSTALL_OPTIONS }) return BridgeAction.Deny("Kurulum seçenekleri: ${INSTALL_OPTIONS.joinToString(" ")}")
        return BridgeAction.Install(size, options)
    }

    private fun logcat(w: List<String>): BridgeAction {
        val app = apps.lastOrNull() ?: return needApp()
        if (w.any { it.startsWith("-f") || it.startsWith("--file") || it.startsWith("--pid") || it.startsWith("--uid") || it.startsWith("-b") || it.startsWith("--buffer") || it == "-c" || it == "--clear" }) {
            return BridgeAction.Deny("Yalnızca izinli uygulamanın günlüğü okunur; bu logcat seçeneği desteklenmiyor.")
        }
        return BridgeAction.Logcat(app, w)
    }

    private fun validInput(w: List<String>): Boolean {
        val rest = w.drop(1).let { if (it.firstOrNull() in INPUT_SOURCES) it.drop(1) else it }
        return when (rest.firstOrNull()) {
            "tap", "swipe", "draganddrop", "motionevent", "press", "roll", "text" -> true
            // Ana ekran, son uygulamalar, güç gibi tuşlar başka uygulamalara götürür; geri tuşu uygulamada kalır.
            "keyevent" -> rest.drop(1).all { it == "--longpress" || it.removePrefix("KEYCODE_") in KEYS }
            else -> false
        }
    }

    private fun denyInput() = BridgeAction.Deny("Bu girişe izin yok. Kullanılabilen: input tap|swipe|text|keyevent (${KEYS.joinToString(" ")})")
    private fun forApp(p: Parsed, app: String?) = if (app in apps) p.run() else needApp()
    private fun needApp() = BridgeAction.Deny("Yalnızca izinli uygulamalar: ${apps.joinToString().ifEmpty { "henüz yok, önce bir uygulama kurun" }}")
    private fun unknown(w: List<String>) = BridgeAction.Deny("Bu izinde kullanılamıyor: ${w.take(2).joinToString(" ")}. $HELP")

    companion object {
        const val OWN_APP = "com.gtarayici.browser"
        const val DEBUG_APP = "com.gtarayici.browser.debug"
        /** Kullanıcı "son uygulamalar"ı temizleyince ayrı ekrandaki uygulama kapanmasın: listede hiç görünmez. */
        private const val NOT_IN_RECENTS = "--activity-exclude-from-recents"
        private const val MAX_MESSAGE = 600
        private const val MAX_OPTION = 40
        const val MAX_APK = 1024L * 1024 * 1024

        const val HELP = "Kullanılabilen: adb install, uninstall, logcat, am start -n, am force-stop, pm clear|grant, run-as, " +
            "input, screencap -p, uiautomator dump /dev/tty, dumpsys meminfo|gfxinfo|package PAKET. Fazlası için telefonda “Tüm telefon” izni gerekir."

        const val OWN_SCREEN_HELP = "Ayrı ekran açık; bu komut ana ekrana giderdi. Komutları tek tek yollayın: input …, am start -n …, " +
            "exec-out screencap -p, exec-out uiautomator dump /dev/tty. Birleşik komutta ekran numarasını yazın (input -d NO, am start --display NO)."

        // `am start -d ADRES` veri adresidir, ekran numarası değil.
        private val SCREEN_COMMAND = Regex("""(?:^|[;&|(\n{'"]|\b(?:do|then|else|exec)\s)\s*(input|screencap|uiautomator|monkey|am start(?:-activity)?|cmd activity start(?:-activity)?)\b([^;&|\n)'"]*)""")

        const val SCREEN_QUERY = "shell:dumpsys activity activities | grep -m1 topResumedActivity; dumpsys window | grep -m1 mCurrentFocus"

        private const val OWN = "gt:"
        private val PACKAGE = Regex("""[A-Za-z]\w*(\.\w+)+""")
        private val LOGCAT_PREFIX = Regex("^export ANDROID_LOG_TAGS=(\"\"|''); exec (?=logcat\\b)")
        private val SYSTEM_WINDOWS = listOf("NotificationShade", "StatusBar", "Keyguard", "BiometricPrompt", "GlobalActions", "null")
        private val SHELL = Regex("^(shell(,[^:]*)?|exec):")
        private val COMPONENT = Regex("""[A-Za-z][\w.]*/[\w.$]+""")
        private val PERMISSION_DIALOG = Regex("""com\.(google\.)?android\.permissioncontroller/.*GrantPermissionsActivity""")
        private val PROPERTY = Regex("""ro\.(build|product)\.[\w.]+""")
        private val START = setOf("start", "start-activity")
        private val INPUT_SOURCES = setOf("touchscreen", "keyboard", "mouse", "stylus", "touchpad", "trackball", "dpad", "gamepad")
        private val KEYS = setOf(
            "4", "BACK", "66", "ENTER", "61", "TAB", "67", "DEL", "112", "FORWARD_DEL", "111", "ESCAPE", "19", "20", "21", "22", "23",
            "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT", "DPAD_CENTER", "92", "93", "PAGE_UP", "PAGE_DOWN", "122", "123", "MOVE_HOME", "MOVE_END",
            "24", "25", "VOLUME_UP", "VOLUME_DOWN", "85", "MEDIA_PLAY_PAUSE", "62", "SPACE",
        )
        private val DUMPS = listOf("meminfo", "gfxinfo", "package")
        private val START_VALUES = setOf("-a", "-d", "-t", "-c", "-i", "--esn", "--windowingMode")
        private val START_EXTRAS = setOf("-e", "--es", "--ez", "--ei", "--el", "--ef", "--eu", "--eia", "--ela", "--esa", "--esal")
        private val START_FLAGS = setOf("-W", "-S", "-D", "--activity-clear-task", "--activity-clear-top", "--activity-new-task", "--activity-single-top")
        private val INSTALL_OPTIONS = setOf("-r", "-t", "-d", "-g")

        /** Kabuk sözcükleri; tırnaksız özel karakter (`;`, `|`, `$`…) içeren komut hiç kabul edilmez. */
        fun words(command: String): List<String>? {
            val out = mutableListOf<String>()
            val word = StringBuilder()
            var inWord = false
            var i = 0
            while (i < command.length) {
                val c = command[i]
                when {
                    c == ' ' || c == '\t' -> if (inWord) {
                        out += word.toString()
                        word.clear()
                        inWord = false
                    }
                    c == '\'' -> {
                        val end = command.indexOf('\'', i + 1).takeIf { it > 0 } ?: return null
                        word.append(command, i + 1, end)
                        inWord = true
                        i = end
                    }
                    c == '"' -> {
                        val end = command.indexOf('"', i + 1).takeIf { it > 0 } ?: return null
                        val inside = command.substring(i + 1, end)
                        if (inside.any { it in "$`\\" }) return null
                        word.append(inside)
                        inWord = true
                        i = end
                    }
                    c == '\\' && i + 1 < command.length && command[i + 1] != '\n' -> {
                        word.append(command[++i])
                        inWord = true
                    }
                    c in ";|&$`<>(){}[]*?~#!\\\n\r" || c < ' ' -> return null
                    else -> {
                        word.append(c)
                        inWord = true
                    }
                }
                i++
            }
            if (inWord) out += word.toString()
            return out
        }

        fun quote(word: String): String = if (word.isNotEmpty() && word.all { it.isLetterOrDigit() && it.code < 128 || it in "-_./:=,%@+" }) word else "'" + word.replace("'", "'\\''") + "'"
    }
}
