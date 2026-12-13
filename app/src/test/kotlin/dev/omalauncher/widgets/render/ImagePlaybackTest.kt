package dev.omalauncher.widgets.render

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.WNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagePlaybackTest {
    private fun needsPlayback(
        drawing: String,
        level: Int = 31,
    ): Boolean {
        val program = Compiler.compile("widget {\n meta { owl: $level }\n Canvas {\n$drawing\n }\n}")
        return canvasNeedsPlayback(program.level, (program.root.single() as WNode.Element).children)
    }

    @Test fun drawingWithTimeDoesNotNeedImagePlayback() {
        assertFalse(needsPlayback("circle(time, 12, 4)"))
    }

    @Test fun olderCanvasesOnlyDrawStillImages() {
        val drawing = """image("~/pet.gif", 0, 0, 20, 20)"""
        assertFalse(needsPlayback(drawing, 30))
        assertTrue(needsPlayback(drawing))
    }

    @Test fun imagesInsideGroupsAndEitherBranchCanPlay() {
        val drawing = """
            let photos = ["~/pet.webp"]
            for photo in photos {
                translate(2, 3) {
                    if time > 1 { circle(4, 4, 2) }
                    else { image(photo, 0, 0, 20, 20) }
                }
            }
        """
        assertTrue(needsPlayback(drawing))
        assertTrue(needsPlayback("""if time > 1 { image("~/pet.gif", 0, 0, 20, 20) }"""))
    }

    @Test fun keptDrawerStopsOnCloseAndRestartsWithoutANewPosition() {
        var hidden = false
        val drawerHidden = { hidden }
        fun plays() = imageShouldPlay(seen = true, started = true, homeCovered = { false }, screenHidden = drawerHidden)

        assertTrue(plays())
        hidden = true
        assertFalse(plays())
        hidden = false
        assertTrue(plays())
    }

    @Test fun aPageMustAlsoBeInViewAndStarted() {
        assertFalse(imageShouldPlay(seen = true, started = true, homeCovered = { true }, screenHidden = { false }))
        assertFalse(imageShouldPlay(seen = false, started = true, homeCovered = { false }, screenHidden = { false }))
        assertFalse(imageShouldPlay(seen = true, started = false, homeCovered = { false }, screenHidden = { false }))
    }

    @Test fun changingCanvasBranchesReleasesOnlyTheDroppedImages() {
        val changes = mutableListOf<Pair<Int, Boolean>>()
        val playback = CanvasPlayback<Int> { image, playing -> changes.add(image to playing) }
        playback.draw(1)
        playback.draw(1)
        playback.draw(2)
        playback.end()
        playback.draw(2)
        playback.draw(3)
        playback.end()
        assertEquals(listOf(1 to true, 2 to true, 3 to true, 1 to false), changes)
        changes.clear()
        playback.end()
        assertEquals(setOf(2 to false, 3 to false), changes.toSet())
        assertEquals(2, changes.size)
    }

    @Test fun replayingCachedLayersKeepsTheImageRunningUntilTheLastCopyIsHidden() {
        val changes = mutableListOf<Boolean>()
        val playback = CanvasPlayback<Int> { _, playing -> changes.add(playing) }
        playback.draw(1)
        playback.end()
        val layer = listOf(1)
        repeat(5) {
            playback.replay(layer)
            playback.draw(1)
            playback.end()
        }
        playback.replay(layer)
        playback.end()
        assertEquals(listOf(true), changes)
        playback.clear()
        playback.clear()
        playback.draw(1)
        playback.end()
        playback.end()
        assertEquals(listOf(true, false, true, false), changes)
    }
}
