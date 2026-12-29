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
import java.io.FileInputStream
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
    enum class Voice { READY, UNSUPPORTED, TOO_SLOW }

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
            if (_voice.value == Voice.TOO_SLOW) _voice.value = Voice.READY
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

    /** DPDFNet (Ceva, Apache-2.0): konuşmayı müzik ve gürültüden ayıran küçük ağ (ağırlıkları 8 bite indirildi). */
    private inner class SpeechModel : VoiceModel {
        private val lock = Any()
        @Volatile private var interpreter: Interpreter? = null
        private var loading = false
        private var closed = false
        private val input = ByteBuffer.allocateDirect(SoundEngine.BINS * 2 * 4).order(ByteOrder.nativeOrder())
        private val output = ByteBuffer.allocateDirect(SoundEngine.BINS * 2 * 4).order(ByteOrder.nativeOrder())

        /** Bir karenin ortalama işlem süresi (ms) ve ölçülen kare sayısı. */
        private var cost = 0f
        private var runs = 0

        fun prepare() {
            synchronized(lock) {
                if (loading || closed || interpreter != null) return
                loading = true
            }
            thread(name = "konusma-agi") {
                val loaded = runCatching {
                    val file = context.assets.openFd(ASSET)
                    val mapped = file.use { fd ->
                        FileInputStream(fd.fileDescriptor).use { it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
                    }
                    // Ağ binlerce küçük işlemden oluşur: XNNPACK'e geçişler kazandırdığından çok zaman alıyor
                    // (Snapdragon 695'te kare başına 5,9 ms; onunla 6,3 ms, 32 bitlik ağla 8,6 ms).
                    Interpreter(mapped, Interpreter.Options().setNumThreads(1).setUseXNNPACK(false))
                }.onFailure { Diagnostics.log("konuşma ağı açılamadı: ${it.javaClass.simpleName}", "oynatıcı") }.getOrNull()
                synchronized(lock) {
                    loading = false
                    cost = 0f
                    runs = 0
                    if (closed) loaded?.close() else interpreter = loaded
                    if (loaded == null) giveUp()
                }
            }
        }

        override fun run(spectrum: FloatArray): Boolean = synchronized(lock) {
            val net = interpreter ?: return false
            // Bu hızda yetişemeyecekse ses kesilmesin diye bir süre olduğu gibi geçer.
            if (runs > WARM_UP && cost * speed > FRAME_BUDGET_MS) {
                if (cost > FRAME_BUDGET_MS) giveUp()
                return false
            }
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
            // Tek bir takılma (bellek temizliği, başka uygulama) ortalamayı bozup özelliği kapattırmasın.
            val spent = minOf((SystemClock.elapsedRealtimeNanos() - started) / 1e6f, FRAME_BUDGET_MS * 3)
            cost = if (runs == 0) spent else cost + (spent - cost) * 0.03f
            runs++
            return true
        }

        private fun giveUp() {
            Diagnostics.log("konuşma ağı durduruldu: kare başına ${"%.1f".format(cost)} ms", "oynatıcı")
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
        const val ASSET = "ses/konusma.tflite"
        const val WARM_UP = 100

        /** Bir kare 10 ms sestir; payı bırakmak için 8 ms'nin üstü yetişemiyor sayılır. */
        const val FRAME_BUDGET_MS = 8f
    }
}
