package dev.omalauncher.ui.home

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.MotionCurve
import dev.omalauncher.widgets.MotionEffect
import kotlin.math.roundToInt

internal fun <T> HyprMotion.spec(effect: MotionEffect, visibilityThreshold: T? = null): FiniteAnimationSpec<T> {
    val strength = amount(effect)
    if (strength == 0f) return snap()
    val scale = when (effect) {
        MotionEffect.Close -> .72f
        MotionEffect.Focus -> .60f
        MotionEffect.Drag -> .64f
        MotionEffect.Resize -> .78f
        MotionEffect.Open -> .88f
        MotionEffect.Layout, MotionEffect.Zoom, MotionEffect.Workspace -> 1f
    }
    val millis = duration.coerceIn(HyprMotion.durations) * scale
    val easing = when (curve) {
        MotionCurve.Standard -> CubicBezierEasing(.22f, .66f + .23f * strength, .27f - .09f * strength, 1f)
        MotionCurve.Snappy -> CubicBezierEasing(.13f, .78f + .21f * strength, .22f - .09f * strength, 1f)
        MotionCurve.Soft -> CubicBezierEasing(.37f, .08f + .18f * strength, .22f, 1f)
        MotionCurve.Spring -> {
            val damping = when (effect) {
                MotionEffect.Close, MotionEffect.Focus -> 1f
                MotionEffect.Layout, MotionEffect.Zoom, MotionEffect.Resize -> .98f - .19f * strength
                else -> .98f - .26f * strength
            }
            val frequency = (if (damping == 1f) 8100f else 6800f / damping) / millis
            return spring(dampingRatio = damping, stiffness = frequency * frequency, visibilityThreshold = visibilityThreshold)
        }
    }
    return tween(durationMillis = millis.roundToInt(), easing = easing)
}
