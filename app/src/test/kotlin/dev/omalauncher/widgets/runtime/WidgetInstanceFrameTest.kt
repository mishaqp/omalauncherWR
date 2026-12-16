package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetInstanceFrameTest {
    private class Nothing : Services {
        override fun browser(
            url: String?,
            js: Boolean,
            zoom: Double,
        ): EmbeddedBrowser = error("no browser")

        override suspend fun cmd(
            command: String,
            timeoutSeconds: Int,
        ): ShellResult = error("no shell")

        override suspend fun http(
            url: String,
            headers: Map<String, String>,
            timeoutSeconds: Int,
            body: ByteArray?,
            method: String,
            pin: String?,
        ): ShellResult = error("no http")

        override fun run(
            command: String,
            done: (ShellResult?) -> Unit,
        ) = error("no run")

        override suspend fun stream(
            command: String,
            onLine: suspend (String) -> Unit,
        ) = error("no stream")

        override suspend fun android(name: String): Value = error("no android")

        override fun act(
            name: String,
            args: List<Value>,
            done: () -> Unit,
        ) = error("no act")

        override fun guestFile(path: String): File = error("no guest")

        override fun fileUpdates(path: String): Flow<String> = error("no files")

        override fun terminal(
            command: String?,
            fontSize: Double?,
        ): EmbeddedTerminal = error("no terminal")
    }

    private fun widget(
        src: String,
        errors: MutableList<String>,
    ) = WidgetInstance(Compiler.compile(src), Nothing(), { errors += it })

    @Test fun activeWindowKeepsItsOwnTileMeasurementsUntilItUnmounts() {
        val w = widget("""widget {
            meta { owl: 21 }
            Text { text: "ok" }
        }""", mutableListOf())
        val first = Any()
        val second = Any()
        w.mountTile(first)
        w.setTile(2, 3, 340.0, 176.0, first)
        w.setTile(3, 2, 348.0, 195.0)
        assertEquals(Num(340.0), w.tile("tileWidth"))
        assertEquals(Num(3.0), w.tile("rows"))
        w.mountTile(second)
        w.unmountTile(first)
        w.setTile(null, null, 189.0, 252.0, second)
        w.setTile(null, null, 120.0, 300.0, first)
        w.setTile(null, null, 348.0, 195.0)
        assertEquals(Num(189.0), w.tile("tileWidth"))
        assertEquals(Num(252.0), w.tile("tileHeight"))
        w.setScreen(189.0, 252.0, second)
        w.setScreenRadius(6.0, second)
        w.setScreen(360.0, 640.0)
        w.setScreenRadius(20.0)
        assertEquals(Num(189.0), w.tile("screenWidth"))
        assertEquals(Num(252.0), w.tile("screenHeight"))
        assertEquals(6.0, w.screenRadiusDp, 0.0)
        w.unmountTile(second)
        w.setScreen(360.0, 640.0)
        w.setScreenRadius(20.0)
        assertEquals(Num(640.0), w.tile("screenHeight"))
        assertEquals(20.0, w.screenRadiusDp, 0.0)
        w.setTile(3, 2, 348.0, 195.0)
        assertEquals(Num(348.0), w.tile("tileWidth"))
        assertEquals(Num(2.0), w.tile("rows"))
    }

    @Test fun streamAndFileReadersRunOffTheWidgetThreadWithoutLosingUpdates() = runBlocking {
        val widgetThread = Thread.currentThread()
        val services = object : Services by Nothing() {
            override suspend fun stream(command: String, onLine: suspend (String) -> Unit) {
                assertTrue(Thread.currentThread() !== widgetThread)
                onLine("""{"n":1}""")
                onLine("""{"n":2}""")
            }

            override fun fileUpdates(path: String) = flow {
                assertTrue(Thread.currentThread() !== widgetThread)
                emit("""{"n":3}""")
            }
        }
        val program = Compiler.compile(
            """widget {
                meta { owl: 21 }
                source a = stream("events") json
                source b = file("~/info") json
                Text { text: a.n + b.n }
            }""",
        )
        val w = WidgetInstance(program, services, { error(it) })
        w.start(this) { true }
        try {
            withTimeout(5_000) { while (w.updates.intValue < 3) delay(5) }
            assertEquals(Num(2.0), (w.read(0) as Obj).fields["n"])
            assertEquals(Num(3.0), (w.read(1) as Obj).fields["n"])
        } finally {
            w.stop().invoke()
        }
    }

    @Test fun stoppingAWidgetDoesNotReportAnInterruptedAndroidRead() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val services = object : Services by Nothing() {
            override suspend fun android(name: String): Value {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        val program = Compiler.compile("widget {\n meta { owl: 21 }\n source sys = android.system every 5s\n Text { text: sys.apps } }")
        val errors = ArrayList<String>()
        val w = WidgetInstance(program, services, { errors += it })
        coroutineScope {
            w.start(this) { true }
            try {
                withTimeout(5_000) { entered.await() }
            } finally {
                w.stop().invoke()
            }
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun everyFrameMovesByTheTimeSinceTheLastFrame() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state x = 0\n every frame { x = x + 100 * dt }\n Text { text: x } }", errors)
        assertTrue(w.runsEachFrame)
        repeat(60) { w.frame(1.0 / 60) }
        assertEquals(100.0, (w.read(0) as Num).v, 1e-9)
        w.frame(60.0)
        assertEquals(110.0, (w.read(0) as Num).v, 1e-9)
        assertTrue(errors.isEmpty())
    }

    @Test fun manyFramesASecondAreNotHeldBack() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state n = 0\n every frame { n = n + 1 }\n Text { text: n } }", errors)
        repeat(120) { w.frame(1.0 / 120) }
        assertEquals(120.0, (w.read(0) as Num).v, 0.0)
        assertTrue(errors.isEmpty())
    }

    @Test fun aWidgetWithoutItRunsNothing() {
        val w = widget("widget {\n meta { owl: 21 }\n state n = 0\n every 1s { n = n + 1 }\n Text { text: n } }", ArrayList())
        assertTrue(!w.runsEachFrame)
        w.frame(0.016)
        assertEquals(0.0, (w.read(0) as Num).v, 0.0)
    }

    @Test fun aTapBetweenSlowFramesReadsTheClockNotTheLastFrame() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state startT = 0\n onTap: { startT = time }\n Text { text: startT } }", errors)
        w.startClock(System.nanoTime() - 5_000_000_000L)
        w.time = 1.0
        w.program.onTap!!.run(w.root, emptyList())
        val tapped = (w.read(0) as Num).v
        assertTrue("tap read $tapped", tapped >= 5.0)
        w.time = 4.0
        assertTrue(w.time() >= tapped)
        assertTrue(errors.isEmpty())
    }

    @Test fun onlyAWallpaperStandsStillAtNoFrames() {
        val body = "state saver = false\n fps: saver ? 0 : 20\n Text { text: time } }"
        val wallpaper = widget("wallpaper \"w\" {\n meta { owl: 32 }\n $body", ArrayList())
        val tile = widget("widget {\n meta { owl: 32 }\n $body", ArrayList())
        assertEquals(20.0, wallpaper.frameRate(), 0.0)
        assertFalse(wallpaper.standsStill)
        wallpaper.write(0, bool(true))
        tile.write(0, bool(true))
        assertTrue(wallpaper.standsStill)
        assertEquals(1.0, tile.frameRate(), 0.0)
        assertFalse(tile.standsStill)
    }

    @Test fun aWallpaperLearnsOnlyWhetherMusicPlays() {
        val media = Obj(mapOf("available" to bool(true), "playing" to bool(true), "title" to Str("a song"), "artist" to Str("a singer"), "app" to Str("a player")))
        assertEquals(Obj(mapOf("available" to bool(true), "playing" to bool(true))), onlyWhetherPlaying(media))
        assertEquals(Obj(emptyMap()), onlyWhetherPlaying(Null))
    }

    @Test fun aHeldClockLendsNoTime() {
        val w = widget("widget {\n meta { owl: 21 }\n state t = 0\n onTap: { t = time }\n Text { text: t } }", ArrayList())
        w.startClock(System.nanoTime() - 5_000_000_000L)
        w.time = 1.0
        w.holdClock()
        w.program.onTap!!.run(w.root, emptyList())
        assertEquals(1.0, (w.read(0) as Num).v, 0.0)
    }

    @Test fun everyFrameReadsTheFramesTime() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state t = 0\n every frame { t = time }\n Text { text: t } }", errors)
        w.startClock(System.nanoTime() - 5_000_000_000L)
        w.time = 1.0
        w.frame(1.0 / 60)
        assertEquals(1.0, (w.read(0) as Num).v, 0.0)
        assertTrue(errors.isEmpty())
    }
}
