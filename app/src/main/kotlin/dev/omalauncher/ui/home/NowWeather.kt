package dev.omalauncher.ui.home

import android.os.SystemClock
import dev.omalauncher.system.readUpTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

internal data class NowCity(val name: String, val latitude: Double, val longitude: Double)

internal data class NowWeather(val celsius: Int, val code: Int)

private const val MINUTE_MS = 60_000L
private const val MAX_REPLY_BYTES = 64 * 1024
private const val MAX_CITY_NAME = 160
private const val MAX_CITIES = 5

internal class NowWeatherClient(
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpsURLConnection },
    now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val forecasts = WeatherCache<NowCity, NowWeather>(30 * MINUTE_MS, now)
    private val searches = WeatherCache<String, List<NowCity>>(MINUTE_MS, now)

    suspend fun search(query: String, language: String): List<NowCity> {
        val name = query.trim()
        if (name.length !in 2..80 || name.any { it.isISOControl() }) throw IOException("Invalid city query")
        val lang = language.substringBefore('-').substringBefore('_').lowercase()
            .takeIf { it.length == 2 && it.all { c -> c in 'a'..'z' } } ?: "en"
        val encoded = URLEncoder.encode(name, "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=$MAX_CITIES&language=$lang&format=json"
        return searches.get(url) { cities(request(url)) }
    }

    suspend fun refreshDelay(city: NowCity) = forecasts.remaining(city)

    suspend fun current(city: NowCity): NowWeather {
        if (city.name.isBlank() || city.name.length > MAX_CITY_NAME || city.name.any { it.isISOControl() } ||
            !validCoordinates(city.latitude, city.longitude)
        ) throw IOException("Invalid city")
        return forecasts.get(city) {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${city.latitude}&longitude=${city.longitude}" +
                "&current=temperature_2m,weather_code&temperature_unit=celsius"
            forecast(request(url))
        }
    }

    private suspend fun request(url: String): JSONObject = withTimeoutOrNull(12_000) {
        withContext(Dispatchers.IO) {
            val http = connect(URL(url))
            val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    http.disconnect()
                }
            }
            try {
                http.instanceFollowRedirects = false
                http.useCaches = false
                http.connectTimeout = 5_000
                http.readTimeout = 7_000
                http.setRequestProperty("Accept", "application/json")
                val status = http.responseCode
                if (status != 200) throw IOException("Open-Meteo HTTP $status")
                val bytes = http.inputStream.use { it.readUpTo(MAX_REPLY_BYTES + 1) }
                if (bytes.size > MAX_REPLY_BYTES) throw IOException("Open-Meteo response too large")
                val reader = JSONTokener(bytes.decodeToString(throwOnInvalidSequence = true))
                val data = reader.nextValue() as? JSONObject ?: throw IOException("Invalid Open-Meteo response")
                if (reader.nextClean() != '\u0000' || data.optBoolean("error")) throw IOException("Open-Meteo error")
                data
            } finally {
                closer.cancel()
            }
        }
    } ?: throw IOException("Open-Meteo timeout")
}

private fun validCoordinates(latitude: Double, longitude: Double) =
    latitude in -90.0..90.0 && longitude in -180.0..180.0

private fun JSONObject.number(field: String) = (opt(field) as? Number)?.toDouble()

private fun JSONObject.place(field: String) =
    (opt(field) as? String)?.trim()?.takeIf { it.isNotEmpty() && it.none { c -> c.isISOControl() } }

private fun cities(data: JSONObject): List<NowCity> {
    if (!data.has("results")) return emptyList()
    val results = data.optJSONArray("results") ?: throw IOException("Invalid Open-Meteo results")
    val cities = mutableListOf<NowCity>()
    for (index in 0 until results.length()) {
        val item = results.optJSONObject(index) ?: continue
        val name = item.place("name") ?: continue
        val latitude = item.number("latitude") ?: continue
        val longitude = item.number("longitude") ?: continue
        if (!validCoordinates(latitude, longitude) || cities.any { it.latitude == latitude && it.longitude == longitude }) continue
        val label = listOfNotNull(name, item.place("admin1"), item.place("country")).distinct().joinToString(", ")
            .take(MAX_CITY_NAME).trimEnd { it.isHighSurrogate() || it.isWhitespace() || it == ',' }
        if (label.isNotEmpty()) cities += NowCity(label, latitude, longitude)
        if (cities.size == MAX_CITIES) break
    }
    if (cities.isEmpty() && results.length() != 0) throw IOException("Invalid Open-Meteo locations")
    return cities
}

private fun forecast(data: JSONObject): NowWeather {
    if (data.has("current_units") && data.optJSONObject("current_units")?.opt("temperature_2m") != "°C") {
        throw IOException("Invalid temperature unit")
    }
    val current = data.optJSONObject("current") ?: throw IOException("Missing current weather")
    val degrees = current.number("temperature_2m") ?: throw IOException("Missing temperature")
    val code = current.number("weather_code") ?: throw IOException("Missing weather code")
    if (degrees !in -100.0..70.0 || code != code.toInt().toDouble() || code.toInt() !in weatherCodes) {
        throw IOException("Invalid current weather")
    }
    return NowWeather(degrees.roundToInt(), code.toInt())
}

private val weatherCodes = setOf(0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99)

private class WeatherCache<K, V : Any>(private val ttl: Long, private val now: () -> Long) {
    private class Entry<V> {
        val lock = Mutex()
        var saved: Long? = null
        var value: V? = null
    }

    private val entries = LinkedHashMap<K, Entry<V>>(8, 0.75f, true)

    private fun lifetime(entry: Entry<V>): Long {
        val saved = entry.saved ?: return 0L
        val age = now() - saved
        val limit = if (entry.value == null) MINUTE_MS else ttl
        return if (age in 0 until limit) limit - age else 0L
    }

    suspend fun remaining(key: K): Long {
        val entry = synchronized(entries) { entries[key] } ?: return 0L
        return entry.lock.withLock { lifetime(entry) }
    }

    suspend fun get(key: K, load: suspend () -> V): V {
        currentCoroutineContext().ensureActive()
        val entry = synchronized(entries) {
            entries.getOrPut(key) {
                if (entries.size >= 16) entries.remove(entries.keys.first())
                Entry()
            }
        }
        return entry.lock.withLock {
            if (lifetime(entry) > 0) return@withLock entry.value ?: throw IOException("Retry later")
            val fresh = try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                entry.value = null
                entry.saved = now()
                throw if (error is IOException) error else IOException("Open-Meteo request failed", error)
            }
            currentCoroutineContext().ensureActive()
            entry.value = fresh
            entry.saved = now()
            fresh
        }
    }
}
