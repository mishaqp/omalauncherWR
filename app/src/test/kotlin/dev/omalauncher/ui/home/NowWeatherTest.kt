package dev.omalauncher.ui.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NowWeatherTest {
    private val city = NowCity("Москва, Россия", 55.75, 37.61)
    private val other = NowCity("Auckland", -36.8, 174.76)
    private val snow = """{"current":{"temperature_2m":-6.7,"weather_code":71}}"""
    private var time = 0L

    private open class Reply(url: URL, val body: String, val status: Int = 200) : HttpURLConnection(url) {
        var closed = false
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream() = body.byteInputStream()
    }

    private fun client(connect: (URL) -> HttpURLConnection) = NowWeatherClient(connect, now = { time })

    private suspend fun failsIO(action: suspend () -> Unit) {
        try {
            action()
            throw AssertionError("Expected IOException")
        } catch (_: IOException) {
        }
    }

    @Test fun invalidInputNeverOpensAConnection() = runBlocking {
        val api = client { throw AssertionError("Unexpected network request") }
        for (text in listOf(" ", " a ", "ab\ncd", "x".repeat(81))) failsIO { api.search(text, "ru") }
        for (bad in listOf(
            city.copy(name = ""), city.copy(name = "a".repeat(161)), city.copy(latitude = -91.0),
            city.copy(longitude = 180.1), city.copy(latitude = Double.NaN), city.copy(longitude = Double.POSITIVE_INFINITY),
        )) failsIO { api.current(bad) }
    }

    @Test fun searchEncodesUserInputAndLimitsAndValidatesDistinctCities() = runBlocking {
        val query = "Тула &count=100#?"
        val entries = (1..7).joinToString(",") { """{"name":"Town $it","latitude":$it,"longitude":2}""" }
        val api = client { url ->
            assertEquals("https://geocoding-api.open-meteo.com/v1/search", url.toString().substringBefore('?'))
            val params = url.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            assertEquals(query, URLDecoder.decode(params.getValue("name"), "UTF-8"))
            assertEquals("5", params["count"])
            assertEquals("ru", params["language"])
            Reply(url, """{"results":[
                {"name":"Missing coordinates"},
                {"name":"Impossible","latitude":-90.1,"longitude":15},
                {"name":"String","latitude":"22","longitude":15},
                {"name":"Тула","admin1":"Тульская область","country":"Россия","latitude":54.2,"longitude":37.6},
                {"name":"Тула","latitude":54.2,"longitude":37.6},
                $entries]}""")
        }
        val results = api.search(" $query ", "RU-ru")
        assertEquals(5, results.size)
        assertEquals(NowCity("Тула, Тульская область, Россия", 54.2, 37.6), results.first())
        assertEquals("Town 4", results.last().name)
    }

    @Test fun missingResultsAreEmptyButBrokenSearchIsNotASuccess() = runBlocking {
        val count = AtomicInteger()
        val api = client { url ->
            count.incrementAndGet()
            Reply(url, """{"generationtime_ms":0.2}""")
        }
        repeat(2) { assertTrue(api.search("zz", "ru").isEmpty()) }
        assertEquals(1, count.get())
        api.search("zz", "en")
        time += 60_000
        api.search("zz", "ru")
        assertEquals(3, count.get())
        for (body in listOf("not json", """{"error":true}""", """{"results":{}}""", """{"results":[{}]}""")) {
            failsIO { client { Reply(it, body) }.search("zz", "en") }
        }
    }

    @Test fun cityNamesAreBoundedForStorageAndLanguageCannotInjectParameters() = runBlocking {
        val api = client { url ->
            assertTrue(url.query.contains("&language=en&"))
            assertFalse(url.query.contains("extra="))
            Reply(url, """{"results":[{"name":"${"a".repeat(159)}🌍","admin1":"Region","country":"Country","latitude":0,"longitude":0}]}""")
        }
        val label = api.search("ab", "ru&extra=1").single().name
        assertEquals("a".repeat(159), label)
    }

    @Test fun forecastUsesOnlyCoordinatesAndDoesNotRedirectOrAcceptExcessBytes() = runBlocking {
        lateinit var reply: Reply
        val api = client { url -> Reply(url, snow).also { reply = it } }
        assertEquals(NowWeather(-7, 71), api.current(city))
        assertEquals("https://api.open-meteo.com/v1/forecast", reply.url.toString().substringBefore('?'))
        assertTrue(reply.url.query.contains("latitude=55.75&longitude=37.61"))
        assertTrue(reply.url.query.contains("current=temperature_2m,weather_code"))
        assertFalse(reply.url.query.contains("name="))
        assertFalse(reply.instanceFollowRedirects)
        assertFalse(reply.useCaches)
        assertTrue(reply.connectTimeout in 1..10_000 && reply.readTimeout in 1..10_000)
        assertTrue(reply.closed)
        failsIO { client { Reply(it, snow, 302) }.current(city) }
        failsIO { client { Reply(it, snow + " ".repeat(65_536)) }.current(city) }
    }

    @Test fun invalidForecastIsNeverRoundedIntoValidData() = runBlocking {
        for (body in listOf(
            "{}", snow.replace("-6.7", "\"-6.7\""), snow.replace("-6.7", "200"), snow.replace("71", "71.2"),
            snow.replace("71", "100"), snow.replace("71", "null"), snow.replace("weather_code", "other"),
            snow + "invalid", snow.replaceFirst("{", """{"current_units":{"temperature_2m":"°F"},"""),
        )) failsIO { client { Reply(it, body) }.current(city) }
    }

    @Test fun concurrentRequestsShareOneFetchPerCityAndExpireAtThirtyMinutes() = runBlocking {
        val count = AtomicInteger()
        val api = client { url ->
            count.incrementAndGet()
            Reply(url, if (url.query.contains("latitude=-36.8")) snow.replace("-6.7", "20.1") else snow)
        }
        val batch = List(12) { async { api.current(city) } }.awaitAll()
        assertTrue(batch.all { it == NowWeather(-7, 71) })
        assertEquals(NowWeather(20, 71), api.current(other))
        time = 1_799_999
        assertEquals(NowWeather(-7, 71), api.current(city))
        assertEquals(2, count.get())
        time++
        api.current(city)
        assertEquals(3, count.get())
    }

    @Test fun reopeningDoesNotExtendTheForecastLifetime() = runBlocking {
        val api = client { url -> Reply(url, snow) }
        api.current(city)
        time = 1_740_000
        api.current(city)
        assertEquals(60_000L, api.refreshDelay(city))
        time += 60_000
        assertEquals(0L, api.refreshDelay(city))
        api.current(city)
        assertEquals(1_800_000L, api.refreshDelay(city))
    }

    @Test fun errorsThrottleOnlyTheFailedCityAndNeverReturnStaleWeather() = runBlocking {
        val count = AtomicInteger()
        val api = client { url -> Reply(url, snow, if (count.incrementAndGet() == 2) 503 else 200) }
        api.current(city)
        time = 1_800_000
        failsIO { api.current(city) }
        time += 59_999
        failsIO { api.current(city) }
        assertEquals(2, count.get())
        assertEquals(NowWeather(-7, 71), api.current(other))
        time++
        api.current(city)
        assertEquals(4, count.get())
    }

    @Test fun cancellingARequestDisconnectsAndDoesNotPoisonTheNextTry() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CountDownLatch(1)
        val api = client { url ->
            if (started.isCompleted) Reply(url, snow) else object : Reply(url, snow) {
                override fun getResponseCode(): Int {
                    started.complete(Unit)
                    if (!stopped.await(8, TimeUnit.SECONDS)) throw AssertionError("Connection left open")
                    throw IOException("Disconnected")
                }
                override fun disconnect() { stopped.countDown() }
            }
        }
        withTimeout(5_000) {
            val first = async { api.current(city) }
            started.await()
            first.cancelAndJoin()
            assertEquals(0L, stopped.count)
            assertEquals(NowWeather(-7, 71), api.current(city))
        }
        try {
            client { throw CancellationException() }.current(city)
            throw AssertionError("Lost cancellation")
        } catch (_: CancellationException) {
        }
    }
}
