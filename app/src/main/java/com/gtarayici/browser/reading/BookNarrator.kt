package com.gtarayici.browser.reading

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.viewer.ReadingPositions
import java.util.Locale

/**
 * Kitapları sesli okur (sesli kitap gibi dinleme).
 *
 * Metin telefonun metin okuma motoruyla (Android TextToSpeech) cihazda seslendirilir; hiçbir sunucuya gönderilmez
 * (seçili ses motoru çevrimdışı çalışıyorsa). Okuma [NarrationService] ön plan hizmetinde sürer: ekran kapalıyken ve
 * uygulama arka plandayken devam eder, bildirimden, kilit ekranından ve kulaklık tuşlarından yönetilir.
 *
 * Kitap, okuyucudaki liste öğeleriyle aynı sırada parçalara ([Segment]) bölünür; okunan parçanın öğesi [item] ile
 * bildirilir, okuyucu onu vurgular ve kaydırarak izler. Kaldığınız yer, okuma konumuna da yazılır.
 */
class BookNarrator(private val context: Context) {
    /** Bir okuma parçası: okuyucu listesindeki öğe, bölüm ve seslendirilecek metin. */
    data class Segment(val item: Int, val chapter: Int, val text: String)

    /** Okuma açık olan kitabın anahtarı (okuyucu bu kitabı gösteriyorsa vurgular). */
    var bookKey by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    var author by mutableStateOf<String?>(null)
        private set
    var cover by mutableStateOf<Bitmap?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    /** Okunan parçanın okuyucu listesindeki öğesi. */
    var item by mutableIntStateOf(-1)
        private set
    var chapter by mutableIntStateOf(0)
        private set
    var chapterTitle by mutableStateOf<String?>(null)
        private set
    var rate by mutableFloatStateOf(1f)
        private set
    var pitch by mutableFloatStateOf(1f)
        private set
    var voiceName by mutableStateOf<String?>(null)
        private set
    /** Metin okuma motoru yok ya da başlatılamadı. */
    var unavailable by mutableStateOf(false)
        private set
    /** Kitabın dili için ses verisi eksik (cihaz dili kullanılıyor). */
    var languageMissing by mutableStateOf(false)
        private set
    /** Uyku zamanlayıcısı: okumanın duracağı an (SystemClock.elapsedRealtime) ya da null. */
    var sleepAt by mutableStateOf<Long?>(null)
        private set
    /** Uyku zamanlayıcısı: bölüm bitince dur. */
    var sleepAtChapterEnd by mutableStateOf(false)
        private set

    val active: Boolean get() = bookKey != null
    val progress: Float get() = if (segments.isEmpty()) 0f else (position + 1f) / segments.size

    /** Durum değişince çağrılır (bildirim ve medya oturumu güncellensin). */
    internal var onChanged: () -> Unit = {}

    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("gtarayici_narrator", Context.MODE_PRIVATE)
    private val positions = ReadingPositions(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private var tts: TextToSpeech? = null
    private var ready = false
    private var segments: List<Segment> = emptyList()
    private var chapterTitles: List<String?> = emptyList()
    private var language: String? = null
    private var detectedLanguage: String? = null
    private var position = 0
    /** Motora sıraya alınmış son parça. */
    private var queuedUpTo = -1
    /** Her yeniden başlatmada artar; eski sıranın geri bildirimleri yok sayılır. */
    private var generation = 0
    private var resumeOnFocusGain = false
    private var sleepChapter = -1

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        handler.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> pause()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    // Konuşma kısılınca anlaşılmaz; kısa kesintilerde (bildirim sesi, arama) duraklatılıp sonra sürdürülür.
                    if (playing) {
                        resumeOnFocusGain = true
                        pause(keepFocus = true)
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    play()
                }
            }
        }
    }

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener(focusListener, handler)
        .setWillPauseWhenDucked(true)
        .build()

    private val sleepRunnable = Runnable {
        Diagnostics.log("uyku zamanlayıcısı doldu; sesli okuma durdu", "sesli okuma")
        sleepAt = null
        pause()
    }

    init {
        rate = prefs.getFloat(KEY_RATE, 1f)
        pitch = prefs.getFloat(KEY_PITCH, 1f)
    }

    /**
     * Kitabı [fromItem] öğesinden başlayarak okur. [texts]: okuyucu listesindeki her öğenin (bölüm, metin) çifti;
     * metni olmayan öğeler (görsel, ayraç) için metin null'dır.
     */
    fun start(
        key: String,
        bookTitle: String,
        bookAuthor: String?,
        bookCover: Bitmap?,
        lang: String?,
        texts: List<Pair<Int, String?>>,
        titles: List<String?>,
        fromItem: Int,
    ) {
        if (bookKey != key || segments.isEmpty()) {
            // Dil, kitabın etiketinden önce metnin kendisinden belirlenir: birçok EPUB'ın dil etiketi yanlış ("en" ya
            // da boş) ve Türkçe metin İngilizce sesle okununca anlaşılmaz oluyordu.
            detectedLanguage = TextCleaner.detectLanguage(texts.asSequence().mapNotNull { it.second }) ?: lang
            val locale = localeOf(detectedLanguage)
            segments = texts.flatMapIndexed { index, (chapterIndex, text) ->
                val clean = text?.let { TextCleaner.forSpeech(it, locale) }.orEmpty()
                if (clean.isEmpty()) emptyList() else Speaker.split(clean).map { Segment(index, chapterIndex, it) }
            }
            chapterTitles = titles
        }
        bookKey = key
        title = bookTitle
        author = bookAuthor
        cover = bookCover
        language = detectedLanguage ?: lang
        unavailable = false
        if (segments.isEmpty()) {
            unavailable = true
            return
        }
        position = segments.indexOfFirst { it.item >= fromItem }.takeIf { it >= 0 } ?: 0
        showPosition()
        voiceName = prefs.getString(voiceKey(), null)
        ensureEngine { play() }
    }

    fun toggle() = if (playing) pause() else play()

    fun play() {
        val engine = tts
        if (engine == null || !ready) {
            if (active) ensureEngine { play() }
            return
        }
        if (segments.isEmpty()) return
        if (audio?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
            Diagnostics.log("ses odağı alınamadı; sesli okuma başlamadı", "sesli okuma")
            return
        }
        playing = true
        resumeOnFocusGain = false
        engine.setSpeechRate(rate)
        engine.setPitch(pitch)
        generation++
        engine.stop()
        queuedUpTo = position - 1
        enqueue(engine, first = true)
        NarrationService.update(context)
        onChanged()
    }

    fun pause(keepFocus: Boolean = false) {
        if (!playing && tts?.isSpeaking != true) return
        playing = false
        generation++
        tts?.stop()
        if (!keepFocus) audio?.abandonAudioFocusRequest(focusRequest)
        NarrationService.update(context)
        onChanged()
    }

    /** Önceki (-1) ya da sonraki (+1) paragrafa geçer; paragrafın ortasındayken geri, paragrafın başına döner. */
    fun skip(delta: Int) {
        if (segments.isEmpty()) return
        position = neighbour(position, delta) { it.item }
        restartAtPosition()
    }

    /** Önceki (-1) ya da sonraki (+1) bölüme geçer; bölümün ortasındayken geri, bölümün başına döner. */
    fun skipChapter(delta: Int) {
        if (segments.isEmpty()) return
        position = neighbour(position, delta) { it.chapter }
        restartAtPosition()
    }

    /** [from] parçasının, [group] ile gruplanan bir sonraki ya da önceki grubunun ilk parçası. */
    private fun neighbour(from: Int, delta: Int, group: (Segment) -> Int): Int {
        val current = group(segments[from])
        if (delta > 0) return segments.indexOfFirst { group(it) > current }.takeIf { it >= 0 } ?: from
        val start = segments.indexOfFirst { group(it) == current }
        if (from > start || start == 0) return start
        val previous = group(segments[start - 1])
        return segments.indexOfFirst { group(it) == previous }
    }

    /** Okuyucuda seçilen öğeden okumaya devam eder. */
    fun seekToItem(target: Int) {
        if (segments.isEmpty()) return
        position = segments.indexOfFirst { it.item >= target }.takeIf { it >= 0 } ?: segments.lastIndex
        restartAtPosition()
    }

    fun changeRate(value: Float) {
        rate = value
        prefs.edit { putFloat(KEY_RATE, value) }
        if (playing) play() else onChanged()
    }

    fun changePitch(value: Float) {
        pitch = value
        prefs.edit { putFloat(KEY_PITCH, value) }
        if (playing) play() else onChanged()
    }

    /** Kitabın diline uygun sesler (önce cihazda kurulu olanlar, sonra kaliteye göre). */
    fun voices(): List<Voice> {
        val engine = tts?.takeIf { ready } ?: return emptyList()
        val wanted = bookLocale().language
        return runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
            .filter { it.locale.language == wanted && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality }.thenBy { it.name })
    }

    fun selectVoice(name: String?) {
        voiceName = name
        prefs.edit { if (name == null) remove(voiceKey()) else putString(voiceKey(), name) }
        applyVoice()
        if (playing) play() else onChanged()
    }

    /** Uyku zamanlayıcısı: [minutes] dakika sonra durur; 0 kapatır. */
    fun sleepAfter(minutes: Int) {
        handler.removeCallbacks(sleepRunnable)
        sleepAtChapterEnd = false
        sleepAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else null
        if (minutes > 0) handler.postDelayed(sleepRunnable, minutes * 60_000L)
        onChanged()
    }

    /** Uyku zamanlayıcısı: bu bölüm bitince dur. */
    fun sleepAtEndOfChapter() {
        handler.removeCallbacks(sleepRunnable)
        sleepAt = null
        sleepAtChapterEnd = true
        sleepChapter = segments.getOrNull(position)?.chapter ?: -1
        onChanged()
    }

    /** Okumayı kapatır (bildirim kalkar). */
    fun close() {
        pause()
        handler.removeCallbacks(sleepRunnable)
        sleepAt = null
        sleepAtChapterEnd = false
        bookKey = null
        title = null
        cover = null
        segments = emptyList()
        item = -1
        NarrationService.update(context)
        onChanged()
    }

    private fun restartAtPosition() {
        showPosition()
        savePosition()
        if (playing) play() else onChanged()
    }

    /** Sıradaki birkaç parça motora önceden verilir; böylece parçalar arasında boşluk olmaz. */
    private fun enqueue(engine: TextToSpeech, first: Boolean = false) {
        val until = (position + LOOKAHEAD).coerceAtMost(segments.lastIndex)
        var flush = first
        while (queuedUpTo < until) {
            val next = queuedUpTo + 1
            val params = Bundle()
            engine.speak(segments[next].text, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, params, "$generation:$next")
            flush = false
            queuedUpTo = next
        }
    }

    private fun parse(id: String?): Pair<Int, Int>? {
        val parts = id?.split(':') ?: return null
        return (parts.getOrNull(0)?.toIntOrNull() ?: return null) to (parts.getOrNull(1)?.toIntOrNull() ?: return null)
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            handler.post {
                val (gen, index) = parse(utteranceId) ?: return@post
                if (gen != generation || index !in segments.indices) return@post
                // Uyku zamanlayıcısı "bölüm sonunda": yeni bölüme geçilince durulur.
                if (sleepAtChapterEnd && segments[index].chapter != sleepChapter) {
                    sleepAtChapterEnd = false
                    position = index
                    showPosition()
                    pause()
                    return@post
                }
                position = index
                showPosition()
                savePosition()
                onChanged()
            }
        }

        override fun onDone(utteranceId: String?) {
            handler.post {
                val (gen, index) = parse(utteranceId) ?: return@post
                if (gen != generation) return@post
                advance(index)
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) = Unit

        @Deprecated("Eski API")
        override fun onError(utteranceId: String?) {
            onError(utteranceId, TextToSpeech.ERROR)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            handler.post {
                val (gen, index) = parse(utteranceId) ?: return@post
                if (gen != generation) return@post
                Diagnostics.log("sesli okuma hatası ($errorCode)", "sesli okuma")
                // Tek bir parça okunamadıysa (ör. motorun sevmediği karakterler) sıradakine geçilir.
                position = maxOf(position, index)
                advance(index)
            }
        }
    }

    /** [index]. parça bitti (ya da okunamadı): sıradakiler motora verilir, kitap bittiyse durulur. */
    private fun advance(index: Int) {
        if (index < segments.lastIndex) {
            tts?.let { enqueue(it) }
            return
        }
        playing = false
        audio?.abandonAudioFocusRequest(focusRequest)
        NarrationService.update(context)
        onChanged()
    }

    private fun showPosition() {
        val segment = segments.getOrNull(position) ?: return
        item = segment.item
        chapter = segment.chapter
        chapterTitle = chapterTitles.getOrNull(segment.chapter)
    }

    private fun savePosition() {
        val key = bookKey ?: return
        val segment = segments.getOrNull(position) ?: return
        positions.set(key, segment.item.toLong())
    }

    private fun ensureEngine(onReady: () -> Unit) {
        if (tts != null && ready) {
            applyLanguage()
            onReady()
            return
        }
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            handler.post {
                ready = status == TextToSpeech.SUCCESS
                if (!ready) {
                    unavailable = true
                    tts?.shutdown()
                    tts = null
                    Diagnostics.log("metin okuma motoru başlatılamadı ($status)", "sesli okuma")
                    onChanged()
                    return@post
                }
                tts?.setAudioAttributes(attributes)
                tts?.setOnUtteranceProgressListener(progressListener)
                applyLanguage()
                if (active) onReady()
            }
        }
    }

    private fun bookLocale(): Locale = localeOf(language)

    private fun localeOf(tag: String?): Locale {
        val locale = tag?.takeIf { it.isNotBlank() }?.let { Locale.forLanguageTag(it.replace('_', '-')) }
            ?.takeIf { it.language.isNotEmpty() && it.language != "und" } ?: return Locale.getDefault()
        // Ülkesiz "tr" yerine "tr-TR": bazı motorlar ülkesiz etikette varsayılan (yabancı) sese düşüyor.
        return if (locale.country.isEmpty() && locale.language == "tr") Locale.forLanguageTag("tr-TR") else locale
    }

    private fun applyLanguage() {
        val engine = tts ?: return
        val result = engine.setLanguage(bookLocale())
        languageMissing = result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED
        if (languageMissing) engine.setLanguage(Locale.getDefault())
        applyVoice()
    }

    /**
     * Seçili ses; seçilmemişse kitabın dilinin cihazda kurulu en iyi sesi açıkça kurulur (yalnızca dil vermek bazı
     * motorlarda başka dilde bir sese düşüyordu).
     */
    private fun applyVoice() {
        val engine = tts ?: return
        val voice = voiceName?.let { name -> runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet()).firstOrNull { it.name == name } }
            ?: voices().firstOrNull()
            ?: return
        runCatching { engine.voice = voice }
        Diagnostics.log("sesli okuma sesi: ${voice.locale.toLanguageTag()} (kalite ${voice.quality})", "sesli okuma")
    }

    private fun voiceKey() = "voice:" + bookLocale().language

    companion object {
        private const val LOOKAHEAD = 3
        private const val KEY_RATE = "rate"
        private const val KEY_PITCH = "pitch"
    }
}
