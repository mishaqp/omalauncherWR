package dev.omalauncher.eta

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.first

internal data class EtaReadingPosition(val message: Int, val offset: Int, val reverse: Boolean, val width: Int) {
    fun offsetFor(reverseLayout: Boolean, viewportWidth: Int) =
        if (reverseLayout == reverse && width == viewportWidth) offset else 0
}

internal class EtaReadingCursor {
    private var seen: EtaReadingPosition? = null

    fun update(mark: EtaReadingPosition?): Boolean {
        if (seen == mark) return false
        seen = mark
        return true
    }
}

@Composable
internal fun EtaSharedPosition(
    model: EtaChatModel,
    state: LazyListState,
    indices: List<Int>,
    active: Boolean,
    onRestore: (atBottom: Boolean) -> Unit = {},
) {
    val cursor = remember(model, state) { EtaReadingCursor() }
    val mapping by rememberUpdatedState(indices)
    val focused = active && LocalWindowInfo.current.isWindowFocused
    val restored by rememberUpdatedState(onRestore)
    val ready = focused && !model.loading && indices.isNotEmpty()
    LaunchedEffect(model, state, ready) {
        if (!ready) return@LaunchedEffect
        val layout = snapshotFlow { state.layoutInfo }.first { it.totalItemsCount > 0 }
        val mark = model.readingPosition
        if (model.historyJump == null && cursor.update(mark)) {
            val row = mark?.let { mapping.indexOf(it.message) } ?: -1
            if (mark != null && row >= 0) {
                restored(false)
                state.scrollToItem(row, mark.offsetFor(layout.reverseLayout, layout.viewportSize.width))
            } else {
                cursor.update(null)
                model.readingPosition = null
                restored(true)
                if (layout.reverseLayout && state.canScrollBackward) state.scrollToItem(0)
            }
        }
        var moving = false
        snapshotFlow {
            val current = state.layoutInfo
            val bottom = if (current.reverseLayout) !state.canScrollBackward else !state.canScrollForward
            val index = mapping.getOrNull(state.firstVisibleItemIndex)
            val anchor = if (bottom || index == null || index < 0) null else
                EtaReadingPosition(index, state.firstVisibleItemScrollOffset, current.reverseLayout, current.viewportSize.width)
            state.isScrollInProgress to anchor
        }.collect { (scrolling, anchor) ->
            if (scrolling || moving) {
                cursor.update(anchor)
                model.readingPosition = anchor
            }
            moving = scrolling
        }
    }
}

internal class EtaChatViewportEvents(initialReveal: Int) {
    private var lastReveal = initialReveal
    private var wasScrolling = false

    fun reveal(value: Int, jumping: Boolean): Boolean {
        if (value == lastReveal) return false
        lastReveal = value
        return !jumping
    }

    fun followAfterScroll(following: Boolean, scrolling: Boolean, canScrollForward: Boolean): Boolean {
        val moved = scrolling || wasScrolling
        wasScrolling = scrolling
        return if (moved) !canScrollForward else following
    }
}

internal data class EtaBottomTarget(val index: Int, val viewportHeight: Int, val rowHeight: Int)

internal fun etaBottomTarget(
    totalItems: Int, viewportHeight: Int, rowHeight: Int, following: Boolean, canScrollForward: Boolean,
): EtaBottomTarget? {
    if (!following || !canScrollForward || totalItems <= 1 || viewportHeight <= 0) return null
    return EtaBottomTarget(totalItems - 1, viewportHeight, rowHeight)
}

internal fun etaChatMenuWidth(windowDp: Float, fontScale: Float, expanded: Boolean): Float {
    val base = if (expanded) 250f else 211f
    val scaled = 64f + (base - 64f) * fontScale.coerceIn(1f, 2f)
    return minOf(scaled, (windowDp - 32f).coerceAtLeast(0f))
}

internal fun etaTakeoverMaxWidth(rowDp: Float): Float = (rowDp - 54f - 40f).coerceAtLeast(0f)

internal fun etaInlineTaskControls(viewportDp: Float, fontScale: Float) =
    etaChatNoticeLimit(viewportDp, fontScale) < 52f * fontScale.coerceAtLeast(1f)

internal fun etaTaskFitsInline(detailsDp: Float) = detailsDp >= 36f

internal fun etaChatNoticeLimit(viewportDp: Float, fontScale: Float): Float {
    val available = (viewportDp - etaComposerBaseHeight(fontScale)).coerceAtLeast(0f)
    val reserve = (available - etaChatHeaderHeight.value).coerceAtLeast(0f)
    return minOf(220f, viewportDp * .32f, available / 2f, maxOf(48f, reserve))
}

internal fun etaHeaderConnection(
    loading: Boolean, archAvailable: Boolean, offline: Boolean, run: EtaRunTelemetry?,
): EtaArchConnection = when {
    loading -> EtaArchConnection.Connecting
    !archAvailable -> EtaArchConnection.Disconnected
    offline -> EtaArchConnection.Offline
    run?.ended == null && run?.codex?.retrying == true && run.retryIssue == EtaDiagnosticsIssue.Network ->
        EtaArchConnection.Reconnecting
    run?.codex != null && run.ended == null && run.agentReady == null -> EtaArchConnection.Starting
    else -> EtaArchConnection.Ready
}
