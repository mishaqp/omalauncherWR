package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopLabTest {
    private val source = """
        widget "Lab" {
            meta { owl: 21 }
            size: 3x2
            minSize: 2x1
            source bat = android.battery
            source other = android.battery
            state count = 0 persist
            Text { text: bat.level }
        }
    """.trimIndent()

    @Test fun widgetPresetsRespectTheGridAndMinimumWhileAppsUseTheirOwnWindow() {
        val widget = Compiler.compile(source)
        assertEquals(listOf(3 to 2, 2 to 1, 4 to 2, 6 to 3), etaWorkshopSizes(widget, 6))
        val wide = Compiler.compile(source.replace("minSize: 2x1", "minSize: 4x2"))
        assertEquals(listOf(4 to 2, 4 to 3), etaWorkshopSizes(wide, 4))
        val app = Compiler.compile("""app "Test" { meta { owl: 8 } Text { text: "OK" } }""")
        assertTrue(etaWorkshopSizes(app, 6).isEmpty())
        assertTrue(EtaWorkshopSource.usedBy(app).isEmpty())
    }

    @Test fun samplesFollowOwlUnitsAndOnlyCoverTheRequestedSources() {
        val data = EtaWorkshopLabData(day = LocalDate.of(1970, 1, 2), minute = 5, level = 0, charging = true,
            tiltX = -50, temperature = 44, playing = false, sdk = 32)
        val kinds = EtaWorkshopSource.usedBy(Compiler.compile(source))
        assertEquals(listOf(EtaWorkshopSource.Battery), kinds)
        assertEquals(setOf("android.battery"), data.samples(kinds).keys)
        val samples = data.samples(EtaWorkshopSource.entries, ZoneOffset.UTC)
        fun field(source: String, key: String) = (samples["android.$source"] as Obj).fields[key]
        assertEquals(Num(86700.0), samples["clock"])
        assertEquals(Num(0.0), field("battery", "level"))
        assertEquals(Num(44.0), field("battery", "temp"))
        assertEquals(TRUE, field("battery", "charging"))
        assertEquals(Num(6.0), field("power", "watts"))
        assertEquals(Num(-30.0), field("motion", "roll"))
        assertEquals(FALSE, field("media", "playing"))
        assertEquals(Str("12L"), field("device", "android"))
    }

    @Test fun liveUpdatesCannotOverwriteASampleAndRestoringUsesTheLatestReading() = runBlocking {
        val program = Compiler.compile(source)
        fun charge(level: Double) = Obj(mapOf("level" to Num(level)))
        val readings = MutableStateFlow<Value>(charge(50.0))
        val services = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Services::class.java)) { _, method, args ->
            when (method.name) {
                "androidUpdates" -> {
                    assertEquals("battery", args.single())
                    readings
                }
                "sound" -> null
                else -> error(method.name)
            }
        } as Services
        val preview = WidgetInstance.Preview()
        val instance = WidgetInstance(program, services, { error(it) }, preview = preview)
        val normal = WidgetInstance(program, services, { error(it) })
        assertThrows(IllegalStateException::class.java) { normal.previewSources(emptyMap()) }
        instance.start(this) { true }
        try {
            withTimeout(2000) { while (!instance.loaded()) yield() }
            instance.setState("count", Num(4.0))
            instance.previewSources(mapOf("android.battery" to charge(0.0)))
            readings.value = charge(63.0)
            withTimeout(2000) { while (preview.live.values.count { it == charge(63.0) } != 2) yield() }
            assertEquals(charge(0.0), instance.androidValue("battery"))
            instance.previewSources(mapOf("android.battery" to charge(100.0)))
            assertEquals(charge(100.0), instance.androidValue("battery"))
            instance.previewSources(emptyMap())
            assertEquals(charge(63.0), instance.androidValue("battery"))
            assertTrue(preview.live.isEmpty())
            assertEquals(Num(4.0), instance.read(program.globals.indexOfFirst { it.name == "count" }))
        } finally {
            instance.stop().invoke()
        }
    }
}
