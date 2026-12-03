package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.render.WidgetStrip
import dev.omalauncher.widgets.runtime.WidgetInstance

@Composable
internal fun SearchFieldFrame(
    style: DrawerSearchStyle?,
    skin: WidgetInstance?,
    focused: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val frame = if (style == null) Modifier else Modifier.frame(
        if (focused && style.borderWidth > 0.dp) maxOf(2.dp, style.borderWidth) else style.borderWidth,
        if (focused) style.accent else style.border,
        style.fill,
        shape = style.radius?.let { RoundedCornerShape(it) } ?: LauncherStyle.shape(14.dp),
    )
    Box(modifier.then(frame)) {
        if (skin != null) {
            WidgetStrip(skin, vertical = false, modifier = Modifier.matchParentSize().clearAndSetSemantics {}.focusProperties { canFocus = false })
        }
        content()
    }
}

@Composable
internal fun DrawerSearchIcon(color: Color) {
    Image(Icons.Search, null, Modifier.padding(end = 8.dp).size(18.dp), colorFilter = ColorFilter.tint(color))
}

@Composable
internal fun DrawerSearchPreview(skin: WidgetInstance) {
    val style = drawerSearchStyle(null, Palette.current, skin = skin)
    Box(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
        val margin = style.sideMargin ?: maxOf(EdgeGap, 12.dp)
        val footer = Modifier.fillMaxWidth().background(style.backdrop)
            .padding(start = margin, end = margin, top = HomeGap, bottom = maxOf(EdgeGap, 6.dp))
        SearchFieldFrame(style, skin, false, footer) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = style.height).padding(start = style.leadingInset ?: 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (style.showIcon) DrawerSearchIcon(style.hint)
                BasicText(
                    style.placeholder ?: stringResource(R.string.drawer_search_apps),
                    style = Mono.copy(color = style.hint, fontSize = style.textSize), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
