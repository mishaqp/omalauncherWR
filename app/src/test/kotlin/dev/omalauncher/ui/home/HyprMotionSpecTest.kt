package dev.omalauncher.ui.home

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.MotionCurve
import dev.omalauncher.widgets.MotionEffect
import dev.omalauncher.widgets.MotionProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HyprMotionSpecTest {
    private fun transition(motion: HyprMotion, effect: MotionEffect = MotionEffect.Layout) =
        TargetBasedAnimation(motion.spec(effect, .003f), Float.VectorConverter, 0f, 1f)

    @Test fun offAndIndividualSwitchesSnap() {
        val off = HyprMotion(MotionProfile.Off)
        val excluded = HyprMotion(effects = emptySet())
        for (effect in MotionEffect.entries) {
            assertEquals(0L, transition(off, effect).durationNanos)
            assertEquals(0L, transition(excluded, effect).durationNanos)
        }
    }

    @Test fun allCurvesRespectTimingAndStayBoundedAtCommonRefreshRates() {
        for (curve in MotionCurve.entries) {
            val custom = HyprMotion(MotionProfile.Custom, intensity = 100, curve = curve)
            val quick = transition(custom.copy(duration = 80))
            val slow = transition(custom.copy(duration = 600))
            assertTrue(quick.durationNanos in 1 until slow.durationNanos)
            for (animation in listOf(quick, slow)) {
                assertEquals(0f, animation.getValueFromNanos(0L), .00001f)
                for (hz in listOf(60, 90, 120, 144)) {
                    for (nanos in 0L until animation.durationNanos step (1_000_000_000L / hz)) {
                        assertTrue(animation.getValueFromNanos(nanos) in 0f..1.05f)
                    }
                }
                assertEquals(1f, animation.getValueFromNanos(animation.durationNanos))
            }
        }
    }

    @Test fun lowerIntensityReducesSpringOvershoot() {
        fun peak(strength: Int): Float {
            val animation = transition(HyprMotion(MotionProfile.Spring, intensity = strength), MotionEffect.Open)
            return (0L..animation.durationNanos step 1_000_000L).maxOf(animation::getValueFromNanos)
        }
        assertTrue(peak(100) > peak(20))
    }
}
