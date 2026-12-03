package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.widgets.render.WidgetStrip
import dev.omalauncher.widgets.runtime.WidgetInstance

internal enum class BottomPanel {
    Standard,
    Custom,
    Hidden;

    enum class Content { Agent, AppSearch, Widget, None }

    fun drawerMenuFallback(swipeUp: String, onFace: Boolean = false) =
        swipeUp == Gestures.NONE && (onFace || this != Standard)

    fun content(drawerShown: Boolean, drawerCommitted: Boolean, faceShowing: Boolean): Content =
        when {
            drawerShown && faceShowing -> if (drawerCommitted) Content.AppSearch else Content.None
            this == Standard -> Content.Agent
            drawerShown && drawerCommitted -> Content.AppSearch
            this == Custom -> Content.Widget
            else -> Content.None
        }

    companion object {
        fun resolve(mode: String, customReady: Boolean): BottomPanel =
            when {
                mode == "hidden" -> Hidden
                mode == "custom" && customReady -> Custom
                else -> Standard
            }
    }
}

internal fun offerFaceDrawerMenuOnBack(
    swipeUp: String,
    onFace: Boolean,
    launcherCovered: Boolean,
    homeBusy: Boolean,
    imeVisible: Boolean,
) = swipeUp == Gestures.NONE && onFace && !launcherCovered && !homeBusy && !imeVisible

@Composable
internal fun BottomPanel.room(
    state: LauncherState,
    vertical: Boolean,
): Dp {
    if (this == BottomPanel.Hidden) return 0.dp
    val pixels =
        when {
            this == BottomPanel.Custom -> if (vertical) state.customPanelWidth else state.customPanelHeight
            vertical -> -1
            else -> state.barHeight.takeIf { it > 0 } ?: -1
        }
    if (pixels >= 0) return with(LocalDensity.current) { pixels.toDp() }
    return if (vertical) PromptBarHeight else PromptBarHeight + HomeGap + EdgeGap
}

@Composable
internal fun CustomBottomPanel(
    instance: WidgetInstance,
    state: LauncherState,
    vertical: Boolean,
    modifier: Modifier = Modifier,
) {
    if (instance.stripIsTurning(vertical)) {
        val room = BottomPanel.Custom.room(state, vertical)
        Spacer(if (vertical) modifier.width(room) else modifier.height(room))
        return
    }

    val size =
        if (vertical) {
            Modifier.fillMaxHeight().widthIn(max = stripMax(vertical = true))
        } else {
            Modifier.fillMaxWidth().heightIn(max = stripMax(vertical = false))
        }
    val padding =
        if (vertical) Modifier else Modifier.padding(start = EdgeGap, top = HomeGap, end = EdgeGap, bottom = EdgeGap)
    WidgetStrip(
        instance,
        vertical,
        modifier
            .then(size)
            .clipToBounds()
            .onSizeChanged {
                if (vertical) state.customPanelWidth = it.width else state.customPanelHeight = it.height
            }.then(padding),
    )
}
