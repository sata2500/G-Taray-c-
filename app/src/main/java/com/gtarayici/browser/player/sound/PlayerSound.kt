@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player.sound

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.gtarayici.browser.diagnostics.Diagnostics
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.tensorflow.lite.Interpreter

/** Bir oynatıcının ses ayarları ve işleyicisi. Ses yalnızca bu cihazda işlenir, hiçbir yere gönderilmez. */
class PlayerSound(private val context: Context) {
    enum class Voice { READY, DOWNLOADING, DOWNLOAD_FAILED, UNSUPPORTED, TOO_SLOW }

    private val _download = MutableStateFlow(0f)

    /** Model inerken ilerleme (0..1). */
    val download: StateFlow<Float> = _download.asStateFlow()

    private val _settings = MutableStateFlow(SoundSettings())
    val settings: StateFlow<SoundSettings> = _settings.asStateFlow()

    private val _voice = MutableStateFlow(Voice.READY)

    /** Konuşma ayırmanın durumu: bu sesin biçimi desteklenmiyor olabilir ya da telefon yetişemez. */
    val voice: StateFlow<Voice> = _voice.asStateFlow()

    /** Oynatma hızı: hızlı oynatmada ağ aynı sürede daha çok ses işler. */
    @Volatile var speed = 1f

    private val model = SpeechModel()

    /** Ses işleyicili oynatıcı parçaları; ExoPlayer.Builder'a verilir. */
    val renderers: DefaultRenderersFactory = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(Processor())).build()
    }

    fun update(change: (SoundSettings) -> SoundSettings) {
        val next = change(_settings.value)
        if (next.voice != VoiceMode.OFF) {
            if (_voice.value == Voice.TOO_SLOW || _voice.value == Voice.DOWNLOAD_FAILED) _voice.value = Voice.READY
            model.prepare()
        }
        _settings.value = next
    }

    fun release() = model.close()

    private inner class Processor : BaseAudioProcessor() {
        private var engine: SoundEngine? = null
        private var samples = FloatArray(0)

        override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
            return inputAudioFormat
        }

        override fun onFlush() {
            val format = inputAudioFormat
            if (format.sampleRate <= 0) return
            val supported = SoundEngine.voiceSupported(format.sampleRate)
            engine = SoundEngine(format.channelCount, format.sampleRate, if (supported) model else null)
            if (!supported) _voice.value = Voice.UNSUPPORTED else if (_voice.value == Voice.UNSUPPORTED) _voice.value = Voice.READY
        }

        override fun onReset() {
            engine = null
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val engine = engine ?: return
            val source = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            val count = source.remaining()
            if (count == 0) return
            if (samples.size < count) samples = FloatArray(count)
            for (i in 0 until count) samples[i] = source.get(i) / 32768f
            inputBuffer.position(inputBuffer.limit())
            engine.process(samples, count / inputAudioFormat.channelCount, _settings.value)
            deliver(engine)
        }

        override fun onQueueEndOfStream() {
            val engine = engine ?: return
            engine.finish(_settings.value)
            deliver(engine)
        }

        private fun deliver(engine: SoundEngine) {
            val count = engine.available * inputAudioFormat.channelCount
            if (count == 0) return
            val buffer = replaceOutputBuffer(count * 2)
            val output = engine.output
            for (i in 0 until count) buffer.putShort(Math.round(output[i] * 32768f).coerceIn(-32768, 32767).toShort())
            buffer.flip()
            engine.consumed()
        }
    }

    /**
     * DPDFNet'in en küçük ağı (Ceva, Apache-2.0): konuşmayı müzik ve gürültüden ayırır. 48 kHz'lik büyük ağın niteliği
     * aynıydı ama 10 ms sese 8–35 ms harcadığından telefonda birkaç saniyede kapanıyordu; bu, yavaş çekirdekte bile 4,3 ms.
     */
    private inner class SpeechModel : VoiceModel {
        private val lock = Any()
        @Volatile private var interpreter: Interpreter? = null
        private var loading = false
        private var closed = false
        private val input = ByteBuffer.allocateDirect(SoundEngine.MODEL_BINS * 2 * 4).order(ByteOrder.nativeOrder())
        private val output = ByteBuffer.allocateDirect(SoundEngine.MODEL_BINS * 2 * 4).order(ByteOrder.nativeOrder())

        private val modelFile = SpeechModelFile(context.filesDir)

        /** Son ölçüm aralığında işleme giden süre (ns), kare sayısı ve art arda yetişilemeyen aralıklar. */
        private var spent = 0L
        private var frames = 0
        private var late = 0

        /** Bu hızda ve üstünde yetişilemiyor (hızlı oynatma); ses o hızda olduğu gibi geçer. */
        private var tooFast = Float.MAX_VALUE

        fun prepare() {
            synchronized(lock) {
                if (loading || closed || interpreter != null) return
                loading = true
            }
            thread(name = "konusma-agi") {
                val file = fetch()
                if (file == null) {
                    synchronized(lock) { loading = false }
                    return@thread
                }
                val loaded = runCatching {
                    val mapped = FileInputStream(file).use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()) }
                    // 8 bitlik ağırlıklar niteliği bozuyor, 16 bitlik olanlar yavaş çekirdekte dört kat yavaş: 32 bit kalır.
                    Interpreter(mapped, Interpreter.Options().setNumThreads(1).setUseXNNPACK(true))
                }.onFailure { Diagnostics.log("konuşma ağı açılamadı: ${it.javaClass.simpleName}", "oynatıcı") }.getOrNull()
                synchronized(lock) {
                    loading = false
                    resetLoad()
                    if (closed) loaded?.close() else interpreter = loaded
                    if (loaded == null) giveUp()
                }
            }
        }

        /** Modelin dosyası; ilk kullanımda iner. İndirilemezse durum bildirilir ve null döner. */
        private fun fetch(): File? {
            if (!modelFile.ready) {
                _download.value = 0f
                _voice.value = Voice.DOWNLOADING
            }
            return try {
                modelFile.get { _download.value = it }.also { _voice.compareAndSet(Voice.DOWNLOADING, Voice.READY) }
            } catch (e: IOException) {
                Diagnostics.log("konuşma modeli indirilemedi: ${e.javaClass.simpleName}", "oynatıcı")
                _voice.value = Voice.DOWNLOAD_FAILED
                _settings.value = _settings.value.copy(voice = VoiceMode.OFF)
                null
            }
        }

        override fun run(spectrum: FloatArray): Boolean = synchronized(lock) {
            val net = interpreter ?: return false
            if (speed >= tooFast) return false
            val started = SystemClock.elapsedRealtimeNanos()
            input.clear()
            input.asFloatBuffer().put(spectrum)
            output.clear()
            if (runCatching { net.run(input, output) }.isFailure) {
                giveUp()
                return false
            }
            output.rewind()
            output.asFloatBuffer().get(spectrum)
            spent += SystemClock.elapsedRealtimeNanos() - started
            if (++frames == WINDOW) return keepsUp()
            return true
        }

        /**
         * Tek karenin süresi yanıltır: yük azken işlemci saatini düşürür, kare uzar ama ses yetişir. Yalnızca işlem art arda
         * üç aralıkta sesin süresinin neredeyse tamamını alıyorsa yetişilemiyordur.
         */
        private fun keepsUp(): Boolean {
            val share = spent / 1e6f * speed / (WINDOW * FRAME_MS)
            late = if (share > MAX_SHARE) late + 1 else 0
            spent = 0
            frames = 0
            if (late < 3) return true
            Diagnostics.log("konuşma ağı yetişemedi: hız $speed, pay %.2f".format(share), "oynatıcı")
            late = 0
            if (speed > 1f) tooFast = speed else giveUp()
            return speed <= 1f && interpreter != null
        }

        private fun resetLoad() {
            spent = 0
            frames = 0
            late = 0
            tooFast = Float.MAX_VALUE
        }

        private fun giveUp() {
            Diagnostics.log("konuşma ağı durduruldu", "oynatıcı")
            interpreter?.close()
            interpreter = null
            _voice.value = Voice.TOO_SLOW
            _settings.value = _settings.value.copy(voice = VoiceMode.OFF)
        }

        fun close() = synchronized(lock) {
            closed = true
            interpreter?.close()
            interpreter = null
        }
    }

    private companion object {
        /** Bir kare 10 ms sestir; yük 2 saniyelik aralıklarla ölçülür. */
        const val FRAME_MS = 10
        const val WINDOW = 200
        const val MAX_SHARE = 0.9f
    }
}
