package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TitleMode
import dev.omalauncher.widgets.WorkspaceMode
import kotlin.math.roundToInt

internal data class PreviewLayout(val width: Int, val height: Int, val plan: WindowPlan)

internal fun previewLayout(scene: HyprLayout, width: Int, height: Int, density: Float, fontScale: Float): PreviewLayout {
    fun px(dp: Int) = (dp * density).roundToInt()
    val style = scene.style
    val bar = style.bar
    val padding = 2 * px(style.outerGap)
    val panel = if (scene.hasWindowBar()) px(bar.height) + px(bar.margin + if (bar.floating) style.outerGap else 0) else 0
    val dock = if (scene.dock) {
        val cell = (((width - 2 * px(8)) / density - 12) / 6).coerceIn(1f, 54f)
        (cell * density).roundToInt() + 2 * px(4)
    } else 0
    val w = (width - padding).coerceAtLeast(0)
    val h = (height - padding - panel - dock).coerceAtLeast(0)
    return PreviewLayout(w, h, windowPlan(scene, w, h, density, fontScale))
}

@Composable
internal fun rememberPreviewLayout(scene: HyprLayout): PreviewLayout {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val width = size.width - insets.getLeft(density, direction) - insets.getRight(density, direction)
    val height = size.height - insets.getTop(density) - insets.getBottom(density)
    return remember(scene, width, height, density) { previewLayout(scene, width, height, density.density, density.fontScale) }
}

@Composable
internal fun HyprPreview(scene: HyprLayout, short: Boolean) {
    val ink = remember(scene.style) { windowInk(scene.style) }
    val style = scene.style
    val bar = style.bar
    val modules = scene.visibleBarModules()
    val outer = style.outerGap * .6f
    val margin = bar.margin * .6f + if (bar.floating) outer else 0f
    val (w, h, plan) = rememberPreviewLayout(scene)
    val content: @Composable () -> Unit = {
        val shape = if (bar.floating) RoundedCornerShape((style.radius * .55f).dp) else RectangleShape
        Row(
            Modifier.fillMaxWidth().padding(horizontal = margin.dp)
                .height((bar.height * .55f).dp).background(ink.surface.copy(alpha = bar.opacity / 100f), shape)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy((bar.spacing * .62f).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (module in modules) {
                when (module) {
                    BarModule.Menu -> Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        WindowGlyph(WindowIcon.Grid, ink.accent, Modifier.size(13.dp))
                        BasicText(stringResource(R.string.hyprland_title), Modifier.padding(start = 4.dp),
                            style = hyprLabel.copy(fontSize = 10.sp, color = ink.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    BarModule.Windows -> for (kind in scene.visible) {
                        WindowGlyph(scene.spec(kind).content.icon, if (kind == scene.focus) ink.accent else ink.muted,
                            Modifier.padding(horizontal = 4.dp).size(12.dp))
                    }
                    BarModule.Add -> WindowGlyph(WindowIcon.Add, ink.muted, Modifier.padding(horizontal = 4.dp).size(13.dp))
                    BarModule.Settings -> WindowGlyph(WindowIcon.Settings, ink.muted, Modifier.padding(horizontal = 4.dp).size(13.dp))
                    BarModule.Workspaces -> Row(
                        Modifier.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (bar.workspaces == WorkspaceMode.Current) {
                            BasicText("1/3", style = hyprLabel.copy(fontSize = 10.sp, color = ink.accent))
                        } else for (index in 1..3) {
                            val tint = if (index == 1) ink.accent else ink.muted
                            if (bar.workspaces == WorkspaceMode.Dots) Spacer(Modifier.size(5.dp).background(tint, CircleShape))
                            else BasicText(index.toString(), style = hyprLabel.copy(fontSize = 10.sp, color = tint))
                        }
                    }
                }
            }
        }
    }
    LeftToRight {
        Column(
            Modifier.padding(bottom = 10.dp).height(if (short) 119.dp else 175.dp)
                .fillMaxWidth().testTag("hypr_preview").clearAndSetSemantics {}
                .clip(RoundedCornerShape(9.dp)).background(Color(0xff2b313c)),
        ) {
            if (modules.isNotEmpty() && !bar.bottom) {
                Spacer(Modifier.height(margin.dp))
                content()
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(outer.dp)) {
                if (plan.tiles.isEmpty()) {
                    WindowGlyph(WindowIcon.Add, ink.accent, Modifier.align(Alignment.Center))
                }
                for ((kind, rect) in plan.tiles) {
                    val x = maxWidth * (rect.x / w.toFloat())
                    val y = maxHeight * (rect.y / h.toFloat())
                    val width = maxWidth * (rect.width / w.toFloat())
                    val height = maxHeight * (rect.height / h.toFloat())
                    MiniWindow(scene, kind, ink, Modifier.offset(x, y).size(width, height))
                }
            }
            if (modules.isNotEmpty() && bar.bottom) {
                content()
                Spacer(Modifier.height(margin.dp))
            }
        }
    }
}

@Composable
private fun MiniWindow(scene: HyprLayout, kind: HyprWindow, ink: WindowInk, modifier: Modifier) {
    val style = scene.style
    val active = scene.focus == kind
    val outline = if (active) ink.accent else ink.line
    val border = if (active) style.border else style.inactiveBorder
    val alpha = (if (active) style.opacity else style.inactiveOpacity) / 100f
    val shape = RoundedCornerShape((style.radius * .55f).dp)
    val frame = if (!style.decorated) Modifier else Modifier.clip(shape)
        .background(ink.surface.copy(alpha = alpha))
        .then(if (border == 0) Modifier else Modifier.border((border * .7f).dp, outline, shape))
    BoxWithConstraints(modifier.clip(RectangleShape).then(frame)) {
        val fileRows = if (maxHeight >= 47.dp) 2 else 1
        val titled = style.decorated && style.title != TitleMode.Hidden && maxHeight >= 32.dp
        val tint = if (active) ink.accent else ink.muted
        if (titled) {
            Row(
                Modifier.fillMaxWidth().height(if (style.title == TitleMode.Full) 20.dp else 16.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WindowGlyph(scene.spec(kind).content.icon, tint, Modifier.size(11.dp))
                if (style.title == TitleMode.Full) {
                    BasicText(stringResource(scene.spec(kind).content.title), Modifier.weight(1f).padding(horizontal = 5.dp),
                        style = hyprLabel.copy(color = ink.text, fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else Spacer(Modifier.weight(1f))
                if (style.zoomButton && scene.visible.size > 1 && (this@BoxWithConstraints.maxWidth >= 148.dp || scene.zoom == kind || !style.closeButton || style.title == TitleMode.Icon)) {
                    WindowGlyph(if (scene.zoom == kind) WindowIcon.Restore else WindowIcon.Expand, ink.muted, Modifier.size(10.dp))
                    Spacer(Modifier.width(6.dp))
                }
                if (style.closeButton) WindowGlyph(WindowIcon.Close, ink.muted, Modifier.size(10.dp))
            }
        }
        val pad = if (style.decorated) (style.padding * .6f).dp else 0.dp
        Box(
            Modifier.fillMaxSize().padding(top = if (titled) 16.dp else 0.dp).padding(horizontal = pad + 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            when {
                !titled -> WindowGlyph(scene.spec(kind).content.icon, tint, Modifier.align(Alignment.Center).size(18.dp))
                scene.spec(kind).content == TileContent.Terminal -> Row(verticalAlignment = Alignment.CenterVertically) {
                    WindowGlyph(scene.spec(kind).content.icon, tint, Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Spacer(Modifier.size(5.dp, 10.dp).background(ink.text))
                }
                scene.spec(kind).content == TileContent.Files -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (n in 0 until fileRows) Row(verticalAlignment = Alignment.CenterVertically) {
                        WindowGlyph(WindowIcon.Files, ink.muted, Modifier.size(9.dp))
                        Spacer(Modifier.width(5.dp))
                        Spacer(Modifier.fillMaxWidth(if (n == 0) .6f else .4f).height(2.dp).background(ink.muted))
                    }
                }
                scene.spec(kind).content != TileContent.Music -> WindowGlyph(scene.spec(kind).content.icon, ink.accent, Modifier.align(Alignment.Center).size(18.dp))
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    WindowGlyph(WindowIcon.Music, ink.accent, Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.fillMaxWidth().height(2.dp).background(ink.line)) {
                        Spacer(Modifier.fillMaxWidth(.36f).fillMaxHeight().background(ink.accent))
                    }
                }
            }
        }
    }
}
