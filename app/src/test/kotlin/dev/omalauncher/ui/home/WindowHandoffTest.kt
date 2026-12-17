package dev.omalauncher.ui.home

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.MotionEffect
import dev.omalauncher.widgets.MotionProfile
import dev.omalauncher.widgets.TileMode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowHandoffTest {
    @Test fun oppositeSwipesUseTheUpPositionEvenBeforeTheNextFrame() {
        for (rate in listOf(60, 90, 120)) for (profile in MotionProfile.entries) {
            for (mode in TileMode.entries) for (landscape in listOf(false, true)) {
                val width = if (landscape) 2160 else 1080
                val height = if (landscape) 1080 else 2160
                fun plan(page: HyprLayout) = windowPlan(page, width, height, 3f, 1f)
                var scene = HyprLayout("desk", mode = mode)
                val first = plan(scene).handles.first()
                withTrack(first.track, HyprMotion(profile), rate) {
                    fun swipe(offset: Float) {
                        val pos = frame.hold()
                        val leading = if (first.horizontal) pos.top else pos.left
                        val grab = leading + 4f
                        val drag = DividerDrag(scene, plan(scene), 0, grab, leading, ::plan)
                        live = drag.move(grab + .75f * offset).handles.first().track.rect()
                        assertEquals(live, frame.current())
                        target = drag.move(grab + offset, ended = true).handles.first().track
                        scene = drag.scene
                        frame.release(target.rect(), MotionEffect.Resize)
                        live = null
                        assertEquals(target.rect(), frame.current())
                    }
                    for (interval in listOf(0, 1, 2, 4, 8)) {
                        swipe(80f)
                        assertEquals(first.cut + 80, plan(scene).handles.first().cut)
                        advance(interval)
                        swipe(-80f)
                        assertEquals("$rate $profile $mode $landscape $interval", first.track, target)
                        advance(1)
                        assertEquals(first.track.rect(), frame.current())
                    }
                }
            }
        }
    }

    @Test fun interruptingAndCancellingHoldsTheDrawnPixelThenResumesTheOriginalMotion() {
        withTrack(WindowBox(0, 100, 800, 8), HyprMotion(), 60) {
            target = target.copy(y = 240)
            advance(4)
            val moving = frame.current()
            assertTrue(moving.top > 100 && moving.top < 240)
            val frozen = frame.hold()
            assertEquals(moving.windowPosition(), frozen.windowPosition())
            advance(6)
            assertEquals(frozen, frame.current())
            frame.cancelHold()
            assertEquals(frozen, frame.current())
            advance(40)
            assertEquals(target.rect(), frame.current())
        }
    }

    private class Track(initial: WindowBox, private val clock: BroadcastFrameClock, private val rate: Int) {
        val frame = WindowFrame()
        var target by mutableStateOf(initial)
        var live by mutableStateOf<Rect?>(null)
        private var stamp = 0L

        suspend fun advance(count: Int) = repeat(count) {
            Snapshot.sendApplyNotifications()
            yield()
            stamp += 1_000_000_000L / rate
            clock.sendFrame(stamp)
            yield()
        }
    }

    private fun withTrack(box: WindowBox, motion: HyprMotion, rate: Int, test: suspend Track.() -> Unit) {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val track = Track(box, clock, rate)
            val composer = Recomposer(coroutineContext)
            val composition = Composition(object : AbstractApplier<Unit>(Unit) {
                override fun insertTopDown(index: Int, instance: Unit) = Unit
                override fun insertBottomUp(index: Int, instance: Unit) = Unit
                override fun move(from: Int, to: Int, count: Int) = Unit
                override fun remove(index: Int, count: Int) = Unit
                override fun onClear() = Unit
            }, composer)
            val job = launch(start = CoroutineStart.UNDISPATCHED) { composer.runRecomposeAndApplyChanges() }
            try {
                composition.setContent { track.frame.bounds(track.target, motion, MotionEffect.Resize) { track.live } }
                track.advance(2)
                track.test()
            } finally {
                composition.dispose()
                composer.cancel()
                job.join()
            }
        }
    }
}
