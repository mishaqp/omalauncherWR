package dev.omalauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagePlaybackTest {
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
