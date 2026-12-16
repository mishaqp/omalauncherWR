package dev.omalauncher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TitleMode
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import dev.omalauncher.widgets.TileClose

internal data class WindowInk(
    val surface: Color = Color(0xff0e1012),
    val text: Color = Color(0xffeff0ef),
    val muted: Color = Color(0xffa6adb0),
    val line: Color = Color(0xff44474b),
    val accent: Color = Color(0xffc2ee87),
)

internal val LocalWindowInk = staticCompositionLocalOf { WindowInk() }

internal fun windowInk(style: HyprStyle): WindowInk {
    val surface = Color(style.background)
    val light = surface.luminance() > .33f
    val text = if (light) Color(0xff141820) else Color(0xffedf3fb)
    return WindowInk(surface, text, lerp(surface, text, .73f), Color(style.inactive), Color(style.accent))
}

internal val TileContent.title get() = when (this) {
    TileContent.Terminal -> R.string.window_terminal
    TileContent.Files -> R.string.window_files
    TileContent.Music -> R.string.window_music
    TileContent.Agent -> R.string.home_widget_ai
    TileContent.Android -> R.string.hypr_android_app
    TileContent.Linux -> R.string.hypr_linux_app
    TileContent.Web -> R.string.hypr_web
    TileContent.OwlApp -> R.string.hypr_owl_app
    TileContent.Owl -> R.string.hypr_owl
    TileContent.Folder -> R.string.home_folder
    TileContent.Shortcut -> R.string.hypr_shortcut
}

internal enum class WindowIcon(val path: String) {
    App("M4 3H20Q22 3 22 5V19Q22 21 20 21H4Q2 21 2 19V5Q2 3 4 3ZM2 9H22M6 6H7M10 6H11"),
    Web("M2 12a10 10 0 1 1 20 0a10 10 0 1 1 -20 0M2 12H22M12 2C6 6 6 18 12 22C18 18 18 6 12 2"),
    Agent("M5 4H19Q22 4 22 7V14Q22 17 19 17H10L5 21V17Q2 17 2 14V7Q2 4 5 4ZM7 10H8M12 10H13M17 10H18"),
    Shortcut("M13 5H20V12M20 5L9 16M8 5H4V20H19V16"),
    Float("M3 16H2V3H17V6M7 9H22V21H7ZM7 13H22"),
    Check("M4 12L9 17L20 6"),
    File("M5 2H14L20 8V22H5ZM14 2V8H20M9 13H16M9 17H14"),
    Home("M3 10L12 2.5L21 10V21H14V14H10V21H3Z"),
    Back("M20 12H4M11 5L4 12L11 19"),
    Up("M5 11L12 4L19 11M12 4V20"),
    Phone("M7 2H17Q19 2 19 4V20Q19 22 17 22H7Q5 22 5 20V4Q5 2 7 2ZM11 18H13"),
    Add("M4 12H20M12 4V20"),
    Terminal("M4 5L11 12L4 19M12 18H20"),
    Files("M2 6Q2 4 4 4H9L12 7H20Q22 7 22 9V18Q22 20 20 20H4Q2 20 2 18ZM2 9H22"),
    Music("M9 18V6L21 3V15M9 18a3.5 2.5 0 1 1-7 0 3.5 2.5 0 1 1 7 0M21 15a3.5 2.5 0 1 1-7 0 3.5 2.5 0 1 1 7 0M9 10L21 7"),
    Close("M5 5L19 19M19 5L5 19"),
    Expand("M4 10V4H10M14 4H20V10M20 14V20H14M10 20H4V14"),
    Restore("M10 4V10H4M14 4V10H20M10 20V14H4M14 20V14H20"),
    Swap("M3 7H20L16 3M21 17H4L8 21"),
    Reset("M4 10A8.5 8.5 0 1 1 5 17M4 4V10H10"),
    Grid("M3 3H21V21H3ZM3 12H21M12 12V21"),
    Settings("M3 7H7M11 7H21M3 17H13M17 17H21M11 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M17 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0"),
}

internal val TileContent.icon get() = when (this) {
    TileContent.Terminal -> WindowIcon.Terminal
    TileContent.Files -> WindowIcon.Files
    TileContent.Music -> WindowIcon.Music
    TileContent.Android -> WindowIcon.Phone
    TileContent.Linux -> WindowIcon.Grid
    TileContent.OwlApp -> WindowIcon.App
    TileContent.Owl -> WindowIcon.Grid
    TileContent.Web -> WindowIcon.Web
    TileContent.Folder -> WindowIcon.Files
    TileContent.Shortcut -> WindowIcon.Shortcut
    TileContent.Agent -> WindowIcon.Agent
}

@Composable
internal fun WindowGlyph(icon: WindowIcon, color: Color, modifier: Modifier = Modifier) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath(Path()) }
    Canvas(modifier.size(17.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun WindowTool(icon: WindowIcon, label: String, tag: String, action: () -> Unit) {
    val color = LocalWindowInk.current.muted
    Box(
        Modifier.width(40.dp).fillMaxHeight().testTag(tag)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center,
    ) { WindowGlyph(icon, color) }
}

internal fun windowHeaderHeight(mode: TitleMode, scale: Float) = when (mode) {
    TitleMode.Hidden -> 0.dp
    TitleMode.Icon -> 36.dp
    TitleMode.Full -> maxOf(40f, 20f * scale + 12f).dp
}

@Composable
internal fun WindowHeader(
    kind: HyprWindow,
    spec: TileSpec,
    focused: Boolean,
    zoomed: Boolean,
    style: HyprStyle,
    height: Dp,
    width: Float,
    canZoom: Boolean,
    onZoom: () -> Unit,
    onHide: () -> Unit,
    menu: () -> Unit,
    modifier: Modifier,
    linuxTitle: String? = null,
    appTitle: String? = null,
    owlTitle: String? = null,
    appBack: (() -> Unit)? = null,
) {
    val ink = LocalWindowInk.current
    val wide = width >= 216f
    val iconOnly = style.title == TitleMode.Icon
    val expand = style.zoomButton && canZoom && (wide || !style.closeButton || iconOnly && width >= 116f)
    val title = appTitle ?: linuxTitle ?: owlTitle ?: stringResource(spec.content.title)
    val zoom = stringResource(if (zoomed) R.string.window_restore else R.string.window_max)
    val more = stringResource(R.string.window_bar_menu)
    Row(
        Modifier.fillMaxWidth().height(height).drawBehind {
            drawLine(ink.text.copy(alpha = .11f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (appBack != null && width >= 136f) {
            WindowTool(WindowIcon.Back, stringResource(R.string.hypr_android_back), "android_back", appBack)
        }
        Row(
            Modifier.weight(1f).fillMaxHeight().testTag("window_title_$kind")
                .then(modifier)
                .then(if (iconOnly) Modifier.semantics { contentDescription = title } else Modifier)
                .combinedClickable(role = Role.Button, onClickLabel = if (canZoom) zoom else more,
                    onLongClickLabel = more, onLongClick = menu, onClick = if (canZoom) onZoom else menu)
                .padding(start = if (wide) 12.dp else 9.dp, end = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = when {
                appTitle != null -> WindowIcon.Phone
                linuxTitle != null -> WindowIcon.Grid
                else -> spec.content.icon
            }
            if (appBack == null || width < 136f || iconOnly || width >= 272f) {
                WindowGlyph(icon, if (focused) ink.accent else lerp(ink.text, ink.muted, .4f))
            }
            if (!iconOnly) BasicText(
                title, style = TextStyle(
                    color = ink.text, fontSize = 13.sp, letterSpacing = (-.2).sp,
                    fontFamily = FontFamily.Monospace,
                ), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (expand) WindowTool(if (zoomed) WindowIcon.Restore else WindowIcon.Expand, zoom, "window_zoom_$kind", onZoom)
        if (style.closeButton) WindowTool(WindowIcon.Close, stringResource(if (spec.close == TileClose.Hide) R.string.window_hide else R.string.hypr_remove_window) + " · " + title, "window_close_$kind", onHide)
    }
}
