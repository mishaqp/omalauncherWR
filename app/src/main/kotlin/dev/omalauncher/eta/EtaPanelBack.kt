package dev.omalauncher.eta

import android.animation.ValueAnimator
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun etaPanelBackProgress(enabled: Boolean, close: () -> Unit): State<Float> {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(enabled) {
        if (enabled && progress.value > 0f) progress.animateTo(0f, tween(140))
    }
    PredictiveBackHandler(enabled) { events ->
        val animate = ValueAnimator.areAnimatorsEnabled()
        val start = progress.value
        try {
            events.collect { event ->
                if (animate) progress.snapTo(start + (1f - start) * event.progress.coerceIn(0f, 1f))
            }
            currentCoroutineContext().ensureActive()
        } catch (cancelled: CancellationException) {
            scope.launch { progress.animateTo(0f, tween(140)) }
            throw cancelled
        }
        close()
    }
    return progress.asState()
}
