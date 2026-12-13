package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveWallpaperOffsetsTest {
    private val steps = mutableListOf<Float>()
    private val offsets = mutableListOf<Float>()
    private fun sender() = LiveWallpaperOffsets({ steps.add(it) }, { offsets.add(it) })
    private val live = sender()

    @Test fun rapidSwipesKeepTheExactLocalOffsetButLimitSystemCalls() {
        for (frame in 0..10) {
            val position = wallpaperPosition(3, frame / 5f, parallax = true, scrolling = true)
            live.update(position, frame * 8L)
            assertEquals(frame / 10f, position.offset, 0f)
        }
        assertEquals(listOf(.5f), steps)
        assertEquals(listOf(0f, .2f, .4f, .6f, .8f, 1f), offsets)
    }

    @Test fun tinyDeltasAccumulateAndTheLastFrameBypassesBothLimits() {
        live.update(WallpaperPosition(5, .496f, true), 10L)
        live.update(WallpaperPosition(5, .497f, true), 30L)
        live.update(WallpaperPosition(5, .4999f, true), 50L)
        live.update(WallpaperPosition(5, .5f, true), 52L)
        live.update(WallpaperPosition(5, .5f, false), 53L)
        live.update(WallpaperPosition(5, .5f, false), 60L)
        assertEquals(listOf(.496f, .4999f, .5f), offsets)
    }

    @Test fun cancelledCurlAndProgrammaticPageChangesSendImmediately() {
        live.update(WallpaperPosition(3, .5f, false), 0L)
        live.update(WallpaperPosition(3, .7f, true), 16L)
        live.update(WallpaperPosition(3, .6f, true), 20L)
        live.update(WallpaperPosition(3, .5f, false), 21L)
        live.update(WallpaperPosition(3, 0f, false), 22L)
        assertEquals(listOf(.5f, .7f, .5f, 0f), offsets)
    }

    @Test fun changedPageCountAndNewLiveWallpaperResendUnchangedPosition() {
        val same = WallpaperPosition(5, .5f, true)
        live.update(WallpaperPosition(3, .5f, true), 20L)
        live.update(same, 21L)
        live.update(same, 22L)
        sender().update(same, 23L)
        assertEquals(listOf(.5f, .25f, .25f), steps)
        assertEquals(listOf(.5f, .5f, .5f), offsets)
    }

    @Test fun disablingParallaxWhileMovingCentersImmediatelyAndOnePageHasAValidStep() {
        live.update(WallpaperPosition(3, .75f, true), 0L)
        live.update(wallpaperPosition(3, 1.5f, parallax = false, scrolling = true), 1L)
        live.update(wallpaperPosition(1, 0f, parallax = true, scrolling = true), 2L)
        assertEquals(listOf(.75f, .5f, .5f), offsets)
        assertEquals(listOf(.5f, 1f), steps)
        assertEquals(.5f, wallpaperPosition(0, 0f, true, false).offset, 0f)
        assertEquals(0f, wallpaperPosition(3, -.3f, true, true).offset, 0f)
        assertEquals(1f, wallpaperPosition(3, 2.3f, true, true).offset, 0f)
    }
}
