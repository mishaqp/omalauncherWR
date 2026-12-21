package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopCompareTest {
    private val source = """
        widget "Version" {
            meta { owl: 34 }
            size: 3x2
            minSize: 2x1
            source bat = android.battery
            source again = android.battery
            source now = clock every 1s
            state count = 0 persist
            onTap: { count = count + 1; screen() }
            Text { text: bat.level }
            screen { Text { text: count } }
        }
    """.trimIndent()
    private val widget = etaCheckWorkshopSource(source, kind = EtaWorkshopKind.Widget)
    private val data = EtaWorkshopLabData(level = 47, day = LocalDate.of(1970, 1, 2), minute = 5)
    private val samples = data.samples(EtaWorkshopSource.entries, ZoneOffset.UTC)

    @Test fun bothDraftsReceiveTheSameInputsAndIndependentLocalState() = runBlocking {
        val older = etaCheckWorkshopSource(source.replace("count = 0", "count = 5"), kind = EtaWorkshopKind.Widget)
        val current = etaWorkshopSampleInstance(widget, samples) { error(it) }
        val previous = etaWorkshopSampleInstance(older, samples) { error(it) }
        val count = widget.program.globals.indexOfFirst { it.name == "count" }
        val now = widget.program.globals.indexOfFirst { it.name == "now" }
        val battery = widget.program.globals.indexOfFirst { it.name == "again" }
        try {
            current.start(this) { true }
            previous.start(this) { false }
            yield()
            for (instance in listOf(current, previous)) {
                assertTrue(instance.loaded())
                assertEquals(FALSE, instance.tile("linux"))
                assertEquals(Num(86700.0), instance.read(now))
                assertEquals(samples["android.battery"], instance.androidValue("battery"))
                assertEquals(samples["android.battery"], instance.read(battery))
            }
            widget.program.onTap!!.run(current.root, emptyList())
            assertTrue(current.preview!!.screenOpen)
            assertFalse(previous.preview!!.screenOpen)
            assertEquals(Num(1.0), current.read(count))
            assertEquals(Num(5.0), previous.read(count))
        } finally {
            current.stop().invoke()
            previous.stop().invoke()
        }
        val reopened = etaWorkshopSampleInstance(widget, samples) { error(it) }
        assertEquals(Num(0.0), reopened.read(count))
        assertFalse(reopened.preview!!.screenOpen)
    }

    @Test fun theDraftHostCannotRunCommandsOrReadTheClipboard() {
        val errors = mutableListOf<String>()
        val app = etaCheckWorkshopSource("""app "Draft" { meta { owl: 8 } state text = "initial" Text { text: text } }""")
        val instance = etaWorkshopSampleInstance(app, samples) { errors += it }
        val text = app.program.globals.indexOfFirst { it.name == "text" }
        instance.runInto("echo untrusted", text)
        assertEquals(Str("initial"), instance.read(text))
        assertTrue(errors.single().contains("couldn't start"))
        instance.pasteInto(text)
        assertEquals(Str(""), instance.read(text))
    }

    @Test fun widgetFramesUseThePreferredGridCellsAndStayWithinTheScreen() {
        assertEquals(EtaWorkshopFrameSize(540, 360, 3 to 2), etaWorkshopFrameSize(widget.program, 6, 1080, 1920))
        assertEquals(EtaWorkshopFrameSize(480, 320, 3 to 2), etaWorkshopFrameSize(widget.program, 6, 1920, 320))
        assertEquals(EtaWorkshopFrameSize(480, 480, 2 to 2), etaWorkshopFrameSize(widget.program, 2, 480, 840))
    }

    @Test fun appsAndGamesUseTheWindowAspectRatioWithABoundedImageSize() {
        for (kind in listOf(EtaWorkshopKind.Game, EtaWorkshopKind.Program)) {
            val program = etaCheckWorkshopSource("""app "Screen" { meta { owl: 8 } Text { text: "OK" } }""", kind = kind).program
            assertEquals(EtaWorkshopFrameSize(1080, 1920, null), etaWorkshopFrameSize(program, 6, 1080, 1920))
            assertEquals(EtaWorkshopFrameSize(2160, 1080, null), etaWorkshopFrameSize(program, 6, 4320, 2160))
        }
    }
}
