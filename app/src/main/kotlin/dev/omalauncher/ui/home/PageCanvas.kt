package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.GridLimit
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import kotlin.math.roundToInt

@Composable
internal fun PageCanvas(
    tiles: TilePage, columns: Int, rows: Int, wallpaper: String, label: (Tile) -> String,
    limits: Map<Tile, GridLimit>, onChange: (TilePage) -> Unit,
) {
    val canvas = remember(tiles, columns, rows, limits) { CanvasPlacement(tiles, columns, rows, limits) }
    if (!canvas.valid) {
        BasicText(stringResource(R.string.page_no_fit), style = Mono.copy(color = Palette.red))
        return
    }
    val keys = canvas.keys
    var choice by remember { mutableStateOf<Tile?>(null) }
    val index = keys.indexOf(choice).coerceAtLeast(0)
    var blocked by remember(canvas) { mutableStateOf(false) }
    fun select(i: Int) {
        choice = keys[i]
        blocked = false
    }
    fun place(i: Int, cell: Cell) {
        val changed = canvas.edit(i, cell)
        blocked = changed == null && cell != tiles.tiles[i].cell
        if (changed != null) onChange(changed)
    }
    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LeftToRight { CanvasGrid(canvas, index, wallpaper, label, ::select, ::place) }
        val empty = keys.isEmpty()
        val hint = when {
            empty -> R.string.pages_empty
            blocked -> R.string.oml43_canvas_blocked
            else -> R.string.oml43_canvas_hint
        }
        BasicText(
            stringResource(hint), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = Mono.copy(color = if (blocked) Palette.red else Palette.foreground, fontSize = TextSize.Small),
        )
        if (empty) return@Column
        val cell = checkNotNull(tiles.tiles[index].cell)
        val options = remember(canvas, index) { canvas.choices(index) }
        CanvasMenu(Modifier.fillMaxWidth(), keys.indices.toList(), index, ::select) { i ->
            val tile = tiles.tiles[i]
            val at = checkNotNull(tile.cell)
            "#${i + 1}   ${label(tile)}   ·   ${at.w}×${at.h}"
        }
        val column = stringResource(R.string.studio_group_column)
        val row = stringResource(R.string.studio_group_row)
        val width = stringResource(R.string.oml43_width)
        val height = stringResource(R.string.oml43_height)
        val change = { to: Cell -> place(index, to) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CanvasMenu(Modifier.weight(1f), options.columns, cell, change) {
                "$column  ${it.x + 1}" + if (it.y == cell.y) "" else " · $row ${it.y + 1}"
            }
            CanvasMenu(Modifier.weight(1f), options.rows, cell, change) {
                "$row  ${it.y + 1}" + if (it.x == cell.x) "" else " · $column ${it.x + 1}"
            }
        }
        if (options.widths.size > 1 || options.heights.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CanvasMenu(Modifier.weight(1f), options.widths, cell, change) { "$width  ${it.w}" }
                CanvasMenu(Modifier.weight(1f), options.heights, cell, change) { "$height  ${it.h}" }
            }
        }
    }
}

@Composable
private fun <T> CanvasMenu(
    modifier: Modifier, options: List<T>, value: T, pick: (T) -> Unit, label: (T) -> String,
) {
    val enabled = options.size > 1
    var open by remember(value, options) { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().frame(1.dp, Palette.border, Palette.surface, radius = 10.dp)
                .clickable(enabled, role = Role.DropdownList) { open = true }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(label(value), Modifier.weight(1f), style = Mono, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (enabled) Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.accent)
        }
        if (open) ChoicePopup(options, value, BelowAnchorStart, onDismiss = { open = false }, onPick = pick, label = label)
    }
}

@Composable
private fun CanvasGrid(
    canvas: CanvasPlacement, index: Int, wallpaper: String, label: (Tile) -> String,
    select: (Int) -> Unit, place: (Int, Cell) -> Unit,
) {
    val column = stringResource(R.string.studio_group_column)
    val row = stringResource(R.string.studio_group_row)
    val commit by rememberUpdatedState(place)
    val columns = canvas.columns
    val rows = canvas.rows
    BoxWithConstraints(Modifier.fillMaxWidth().frame(1.dp, Palette.border, Palette.surface).padding(5.dp)) {
        val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val stepX = maxWidth / columns
        val stepY = minOf(stepX, 52.dp, window * .44f / rows).coerceAtLeast(18.dp).coerceAtMost(864.dp / rows)
        val line = with(LocalDensity.current) { TextSize.Small.toDp() * 1.4f }
        fun ink(fill: Color) = if (fill.luminance() > .179f) Color.Black else Color.White
        var drag by remember(canvas, stepX, stepY) { mutableStateOf<Cell?>(null) }
        fun slot(cell: Cell) = Modifier.offset(stepX * cell.x, stepY * cell.y).size(stepX * cell.w, stepY * cell.h)
        val dot = Palette.foreground.copy(alpha = .55f)
        Box(Modifier.fillMaxWidth().height(stepY * rows)) {
            WallpaperPreview(wallpaper, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Palette.background.copy(alpha = .56f)).drawBehind {
                for (y in 0 until rows) for (x in 0 until columns) {
                    drawCircle(dot, 1.5.dp.toPx(), Offset((x + .5f) * stepX.toPx(), (y + .5f) * stepY.toPx()))
                }
            })
            canvas.page.tiles.forEachIndexed { i, tile ->
                val cell = checkNotNull(tile.cell)
                val active = i == index
                val name = label(tile)
                val number = (i + 1).toString()
                val touch = Modifier.pointerInput(canvas, stepX, stepY) {
                    var down = Offset.Zero
                    var held = false
                    fun release() {
                        if (held) drag = null
                        held = false
                    }
                    try {
                        detectDragGestures(
                            orientationLock = null,
                            onDragStart = { first, _, _ ->
                                held = drag == null
                                if (held) {
                                    down = first.position
                                    select(i)
                                    drag = cell
                                }
                            },
                            onDragCancel = ::release,
                            onDragEnd = {
                                if (held) drag?.let { commit(i, it) }
                                release()
                            },
                        ) { change, _ ->
                            if (held) {
                                change.consume()
                                val delta = change.position - down
                                drag = cell.copy(
                                    x = cell.x + (delta.x / stepX.toPx()).roundToInt(),
                                    y = cell.y + (delta.y / stepY.toPx()).roundToInt(),
                                )
                            }
                        }
                    } finally {
                        release()
                    }
                }
                Box(
                    slot(cell).then(touch).clickable(role = Role.Button) { if (drag == null) select(i) }
                        .semantics {
                            selected = active
                            contentDescription = "#$number · $name · $column ${cell.x + 1} · $row ${cell.y + 1} · ${cell.w}×${cell.h}"
                        }.padding(1.dp).frame(
                            if (active) 2.dp else 1.dp, if (active) Palette.accent else Palette.muted,
                            if (active) Palette.accent else Palette.background.copy(alpha = .93f), radius = 7.dp,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val tall = stepY * cell.h >= line * 2 + 4.dp
                    val caption = when {
                        stepX * cell.w >= 72.dp -> "#$number  $name"
                        tall -> "$number\n${initials(name)}"
                        else -> number
                    }
                    BasicText(
                        caption,
                        Modifier.padding(horizontal = 3.dp).clearAndSetSemantics {},
                        style = Mono.copy(fontSize = TextSize.Small, color = if (active) ink(Palette.accent) else Palette.foreground,
                            textAlign = TextAlign.Center),
                        maxLines = if (tall) 2 else 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            drag?.let { target ->
                val valid = canvas.fits(index, target)
                val color = if (valid) Palette.accent else Palette.red
                val visible = target.copy(x = target.x.coerceIn(0, columns - target.w), y = target.y.coerceIn(0, rows - target.h))
                Box(
                    slot(visible).padding(1.dp).frame(2.dp, ink(color), color.copy(alpha = .93f), radius = 7.dp),
                    contentAlignment = Alignment.Center) {
                    BasicText(
                        if (valid) "✓" else "×", Modifier.clearAndSetSemantics {},
                        style = Mono.copy(color = ink(color), fontSize = TextSize.Title),
                    )
                }
            }
        }
    }
}
