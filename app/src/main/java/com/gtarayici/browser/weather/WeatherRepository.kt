package com.gtarayici.browser.weather

import androidx.core.content.edit
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Ana sayfada gösterilen anlık hava durumu. [code] WMO hava kodudur. */
data class Weather(val temperature: Int, val code: Int, val day: Boolean, val fetchedAt: Long)

/**
 * Ana sayfadaki küçük hava durumu çipi.
 *
 * Konum izni verilmedikçe hiçbir istek yapılmaz. Konum yaklaşık olarak (iki ondalık basamak, ~1 km) Open-Meteo'ya
 * gönderilir; hesap, anahtar ya da çerez kullanılmaz. Sonuç [TTL_MS] boyunca saklanır, ana sayfa her açıldığında
 * yeniden istenmez.
 */
class WeatherRepository(
    private val context: Context,
    private val client: Client,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("gtarayici_weather", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _weather = MutableStateFlow(readCached())
    val weather: StateFlow<Weather?> = _weather.asStateFlow()

    private var job: Job? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, on) }
        _enabled.value = on
        if (on) refresh() else job?.cancel()
    }

    /** Süresi dolduysa hava durumunu yeniler. İzin yoksa ya da kapalıysa hiçbir şey yapmaz. */
    fun refresh(force: Boolean = false) {
        if (!_enabled.value || !hasPermission()) return
        val cached = _weather.value
        if (!force && cached != null && System.currentTimeMillis() - cached.fetchedAt < TTL_MS) return
        if (job?.isActive == true) return
        job = scope.launch {
            val location = withTimeoutOrNull(LOCATION_TIMEOUT_MS) { location() } ?: return@launch
            val result = withContext(Dispatchers.IO) { fetch(location.latitude, location.longitude) } ?: return@launch
            _weather.value = result
            prefs.edit()
                .putInt(KEY_TEMP, result.temperature)
                .putInt(KEY_CODE, result.code)
                .putBoolean(KEY_DAY, result.day)
                .putLong(KEY_AT, result.fetchedAt)
                .apply()
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun location(): Location? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        val recent = providers
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (recent != null && System.currentTimeMillis() - recent.time < LOCATION_MAX_AGE_MS) return recent
        val provider = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: return recent
        return suspendCancellableCoroutine { continuation ->
            val cancel = androidx.core.os.CancellationSignal()
            continuation.invokeOnCancellation { cancel.cancel() }
            runCatching {
                LocationManagerCompat.getCurrentLocation(manager, provider, cancel, ContextCompat.getMainExecutor(context)) { found ->
                    if (continuation.isActive) continuation.resume(found ?: recent)
                }
            }.onFailure { if (continuation.isActive) continuation.resume(recent) }
        }
    }

    private fun fetch(latitude: Double, longitude: Double): Weather? = runCatching {
        // Yaklaşık konum: iki ondalık basamak (~1 km).
        val lat = String.format(Locale.US, "%.2f", latitude)
        val lon = String.format(Locale.US, "%.2f", longitude)
        val request = Request(
            url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day",
            connectTimeout = 10L to TimeUnit.SECONDS,
            readTimeout = 10L to TimeUnit.SECONDS,
            cookiePolicy = Request.CookiePolicy.OMIT,
        )
        client.fetch(request).use { response ->
            if (response.status !in 200..299) return@runCatching null
            val current = JSONObject(response.body.string()).getJSONObject("current")
            Weather(
                temperature = kotlin.math.round(current.getDouble("temperature_2m")).toInt(),
                code = current.optInt("weather_code"),
                day = current.optInt("is_day", 1) == 1,
                fetchedAt = System.currentTimeMillis(),
            )
        }
    }.getOrNull()

    private fun readCached(): Weather? {
        val at = prefs.getLong(KEY_AT, 0L)
        if (at == 0L || System.currentTimeMillis() - at > STALE_MS) return null
        return Weather(prefs.getInt(KEY_TEMP, 0), prefs.getInt(KEY_CODE, 0), prefs.getBoolean(KEY_DAY, true), at)
    }

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TEMP = "temperature"
        private const val KEY_CODE = "code"
        private const val KEY_DAY = "day"
        private const val KEY_AT = "fetched_at"
        const val TTL_MS = 30 * 60_000L
        /** Bundan eski kayıt hiç gösterilmez. */
        private const val STALE_MS = 6 * 60 * 60_000L
        private const val LOCATION_MAX_AGE_MS = 2 * 60 * 60_000L
        private const val LOCATION_TIMEOUT_MS = 15_000L
    }
}

/** WMO hava kodunun kabaca sınıfı. */
enum class WeatherKind { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM }

fun weatherKind(code: Int): WeatherKind = when (code) {
    0 -> WeatherKind.CLEAR
    1, 2 -> WeatherKind.PARTLY
    3 -> WeatherKind.CLOUDY
    45, 48 -> WeatherKind.FOG
    in 51..57 -> WeatherKind.DRIZZLE
    in 61..67, in 80..82 -> WeatherKind.RAIN
    in 71..77, 85, 86 -> WeatherKind.SNOW
    in 95..99 -> WeatherKind.STORM
    else -> WeatherKind.CLOUDY
}
