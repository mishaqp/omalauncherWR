package dev.omalauncher.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.render.LocalLongPressClaim
import dev.omalauncher.widgets.render.LongPressClaim
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.foundation.pager.PagerState
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.zIndex
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.isFacePage
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.WidgetLayout
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.appwidgets.WidgetGrid
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.frame

internal fun gridGapLimit(extent: Int, count: Int, minCell: Int): Int {
    if (count <= 1) return extent
    val cell = minOf(minCell, (extent - extent / 4) / count)
    return minOf(extent / (2 * count - 1), (extent - cell * count) / (count - 1))
}

internal fun WidgetDimensions.minimumRowPixels(turned: Boolean): Int =
    if (turned) minResizeWidth.takeIf { horizontal && it > 0 } ?: width
    else minResizeHeight.takeIf { vertical && it > 0 } ?: height

private fun widgetGap(requested: Int, extent: Int, count: Int, limits: List<Pair<Int, Int>>): Int {
    var gap = requested
    for ((span, pixels) in limits) {
        if (span !in 1 until count || pixels <= 0) continue
        val room = extent.toLong() * span - pixels.toLong() * count
        gap = minOf(gap.toLong(), room.coerceAtLeast(0L) / (count - span)).toInt()
    }
    return gap
}

@Immutable
internal class Grid(
    val width: Int,
    val height: Int,
    requestedGap: Int,
    val pad: GridPad,
    val cols: Int,
    val turned: Boolean = false,
    portraitRows: Int? = null,
    used: Int = 0,
    val per: Int = 1,
    requestedRows: Int = 0,
    minCell: Int = 16,
    private val rowMinimums: List<Pair<Int, Int>> = emptyList(),
    private val requestedGapX: Int? = null,
    private val requestedGapY: Int? = null,
    private val columnMinimums: List<Pair<Int, Int>> = emptyList(),
) {
    private val across = (width - pad.left - pad.right).coerceAtLeast(1)
    private val down = (height - pad.top - pad.bottom).coerceAtLeast(1)
    private val preferredRows =
        when {
            requestedRows != 0 -> requestedRows
            turned -> portraitRows ?: squareRows(down + requestedGap, across + requestedGap, cols)
            else -> squareRows(across + requestedGap, down + requestedGap, cols)
        }
    private fun gapsFor(count: Int, requested: Int, min: Int): IntSize {
        val xLimit = gridGapLimit(across, if (turned) count else cols, min)
        val yLimit = gridGapLimit(down, if (turned) cols else count, min)
        val inherited = minOf(requested, xLimit, yLimit)
        val x = requestedGapX?.let {
            widgetGap(minOf(it, xLimit), across, if (turned) count else cols, if (turned) rowMinimums else columnMinimums)
        }
        val y = requestedGapY?.let {
            widgetGap(minOf(it, yLimit), down, if (turned) cols else count, if (turned) columnMinimums else rowMinimums)
        }
        return IntSize(x ?: inherited, y ?: inherited)
    }

    val rows = when {
        requestedRows == 0 || preferredRows <= used || rowMinimums.isEmpty() -> maxOf(used, preferredRows)
        else -> {
            val floor = maxOf(used, Style.ROWS.range.first)
            val extent = if (turned) across else down
            (preferredRows downTo floor).firstOrNull { count ->
                val gaps = gapsFor(count, requestedGap, minCell)
                val spacing = if (turned) gaps.width else gaps.height
                rowMinimums.all { (span, pixels) ->
                    (extent.toLong() + spacing) * span >= (pixels.toLong() + spacing) * count
                }
            } ?: floor
        }
    }
    private val horizontal = if (turned) rows else cols
    private val vertical = if (turned) cols else rows
    private val gaps = gapsFor(rows, requestedGap, minCell)
    val gapX get() = gaps.width
    val gapY get() = gaps.height
    val cellW = (across + gapX) / horizontal.toFloat()
    val cellH = (down + gapY) / vertical.toFloat()
    val widgetGrid = WidgetGrid(cols, rows, cellW, cellH, gapX, turned, gapY)

    fun rect(c: Cell) =
        if (turned) {
            rect(c.y, c.x, c.bottom, c.right)
        } else {
            rect(c.x, c.y, c.right, c.bottom)
        }

    fun rect(
        item: HomeItem,
        c: Cell,
    ) = if (item.isFace) IntRect(0, 0, width, height) else rect(c)

    private fun rect(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ) = IntRect(
        (pad.left + x0 * cellW).roundToInt(),
        (pad.top + y0 * cellH).roundToInt(),
        (pad.left + x1 * cellW - gapX).roundToInt(),
        (pad.top + y1 * cellH - gapY).roundToInt(),
    )

    val actionSpace get() = IntSize(across, down)

    fun actionRect(tile: IntRect, size: IntSize, margin: Int, inset: Int): IntRect {
        val above = tile.top - size.height - margin
        val below = tile.bottom + margin
        val lastTop = height - pad.bottom - size.height
        val offset = when {
            above >= pad.top -> IntOffset(tile.left, above)
            below <= lastTop -> IntOffset(tile.left, below)
            else -> IntOffset(tile.center.x - size.width / 2, tile.top + inset)
        }
        val left = offset.x.coerceAtMost(width - pad.right - size.width).coerceAtLeast(pad.left)
        val top = offset.y.coerceAtMost(lastTop).coerceAtLeast(pad.top)
        return IntRect(IntOffset(left, top), size)
    }

    fun fit(
        c: Cell,
        item: HomeItem,
    ): Cell {
        val w = if (item.resizable) c.w.coerceIn(1, cols) else 1
        val h = if (item.resizable) c.h.coerceIn(1, rows) else 1
        return Cell(c.x.coerceIn(0, cols - w), c.y.coerceIn(0, rows - h), w, h)
    }

    fun colLine(p: Offset) = (if (turned) line(p.y, pad.top, cellH, gapY) else line(p.x, pad.left, cellW, gapX)).coerceIn(0, cols)

    fun rowLine(p: Offset) = (if (turned) line(p.x, pad.left, cellW, gapX) else line(p.y, pad.top, cellH, gapY)).coerceIn(0, rows)

    private fun line(
        px: Float,
        start: Int,
        cell: Float,
        gap: Int,
    ) = ((px - start + gap / 2f) / cell).roundToInt()

    fun side(p: Offset) = (p.x / width).toInt().coerceIn(0, per - 1)

    fun local(
        p: Offset,
        side: Int,
    ) = p - Offset((side * width).toFloat(), 0f)

    fun screen(
        r: IntRect,
        side: Int,
    ) = r.translate(side * width, 0)
}

internal fun occupiedRows(item: HomeItem, cell: Cell?): Int =
    when {
        item.isFace -> 0
        cell != null -> if (item.resizable) cell.bottom else cell.y + 1
        item is AndroidWidgetItem -> item.size.second
        else -> 0
    }

private fun squareRows(
    short: Int,
    long: Int,
    cols: Int,
) = if (short <= 0) 1 else (long / (short / cols.toFloat())).toInt().coerceIn(1, MAX_CELL_ASPECT * cols)

private const val MAX_CELL_ASPECT = 4

private fun WidgetLayout.placed(
    items: List<HomeItem>,
    g: Grid,
): List<Pair<HomeItem, Cell>> {
    val owner = owner(items)?.key
    return items.mapNotNull { item -> if (item.key == owner) item to Cell(0, 0, g.cols, g.rows) else cell(item.key)?.let { item to g.fit(it, item) } }
}

@Immutable
internal data class GridPad(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

internal fun IntRect.has(p: Offset) = p.x >= left && p.x < right && p.y >= top && p.y < bottom

private fun Grid.edges(e: Edges) = if (turned) Edges(left = e.top, top = e.left, right = e.bottom, bottom = e.right) else e

private data class Edges(
    val left: Boolean,
    val top: Boolean,
    val right: Boolean,
    val bottom: Boolean,
) {
    val any get() = left || top || right || bottom
}

/** Android's back gesture claims the outermost strip of the screen's side edges. */
private fun edgesAt(
    rect: IntRect,
    p: Offset,
    grab: Int,
    sideGrab: Int,
): Edges {
    val inY = p.y > rect.top - grab && p.y < rect.bottom + grab
    val inX = p.x > rect.left - grab && p.x < rect.right + grab
    val gx = minOf(sideGrab, rect.width / 3)
    val gy = minOf(grab, rect.height / 3)
    return Edges(
        left = inY && p.x > rect.left - grab && p.x < rect.left + gx,
        top = inX && p.y > rect.top - grab && p.y < rect.top + gy,
        right = inY && p.x < rect.right + grab && p.x > rect.right - gx,
        bottom = inX && p.y < rect.bottom + grab && p.y > rect.bottom - gy,
    )
}

internal class Carry(
    val item: HomeItem,
    val from: Int,
    val cell: Cell,
    val grab: Offset,
)

@Stable
internal class Arrange {
    var carry by mutableStateOf<Carry?>(null)

    var finger by mutableStateOf(Offset.Zero)

    var page by mutableIntStateOf(0)
    var preview by mutableStateOf<GridDrop?>(null)

    var folder by mutableStateOf<String?>(null)

    var naming by mutableStateOf(false)

    var bar by mutableStateOf<IntRect?>(null)

    var holding by mutableStateOf(false)

    fun drop() {
        carry = null
        preview = null
        holding = false
    }
}

internal const val PAGES_KEPT_EITHER_SIDE = 2

@Stable
internal class TilesMadeOutOfSight {
    private val made = mutableStateMapOf<String, Unit>()

    operator fun contains(key: String) = key in made

    fun make(key: String) {
        made[key] = Unit
    }

    fun keepOnly(keys: Set<String>) {
        (made.keys.toSet() - keys).forEach(made::remove)
    }
}

internal fun nearestFirst(
    current: Int,
    count: Int,
    reach: Int,
): List<Int> = (0..reach).flatMap { listOf(current + it, current - it) }.distinct().filter { it in 0 until count }

@Composable
internal fun HomeGrid(
    pager: PagerState,
    curl: PageCurlStage,
    keepClear: GridPad,
    slots: List<List<Int>>,
    full: (Int) -> Boolean,
    itemsOn: (Int) -> List<HomeItem>,
    layout: WidgetLayout,
    onMeasured: (GridBounds, Int, Int) -> Unit,
    widgetState: LauncherState,
    arrange: Arrange,
    selected: String?,
    locked: Boolean,
    onSelect: (String?) -> Unit,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onLongPressEmpty: () -> Unit,
    onDoubleTap: (() -> Unit)?,
    feed: @Composable (Int) -> Unit,
    invite: @Composable () -> Unit,
    onNoRoom: (HomeItem) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
    onGroup: (Shortcut, HomeItem) -> Unit,
    onReorder: (Shortcut, String?) -> Unit,
    onRenameFolder: (Folder, String) -> Unit,
    modifier: Modifier = Modifier,
    room: Dp = 0.dp,
    turned: Boolean = false,
    side: HomeSide? = null,
    per: Int = 1,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val claims = remember { LongPressClaim() }
    val latestRender by rememberUpdatedState(render)
    val tiles = remember { HashMap<String, MovableTile>() }
    val tile: @Composable (HomeItem, Modifier, Boolean) -> Unit =
        remember {
            { item, modifier, selected ->
                // Moved, a tile whose page the pager set aside brought its deactivated nodes along, and Compose crashed
                // measuring or updating them (Play, 0.12.1).
                val held = tiles[item.key]?.takeUnless { it.setAside }
                val t = held ?: MovableTile { t, i, m, s -> latestRender(i, m.then(TileAttached(t)), s) }.also { tiles[item.key] = it }
                t.content(item, modifier, selected)
            }
        }
    val latestSlots by rememberUpdatedState(slots)
    val latestItemsOn by rememberUpdatedState(itemsOn)
    LaunchedEffect(tiles) {
        snapshotFlow { latestSlots.flatten().flatMap(latestItemsOn).flatMapTo(HashSet()) { listOf(it.key) + (it as? Folder)?.apps?.map { a -> a.key }.orEmpty() } }
            .collect { tiles.keys.retainAll(it) }
    }

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val height = constraints.maxHeight
        val width = constraints.maxWidth / per
        val gap = with(density) { HomeGap.roundToPx() }
        val gapX = with(density) { LauncherStyle.style[Style.GRID_GAP_X].takeIf { it >= 0 }?.dp?.roundToPx() }
        val gapY = with(density) { LauncherStyle.style[Style.GRID_GAP_Y].takeIf { it >= 0 }?.dp?.roundToPx() }
        val minCell = with(density) { 16.dp.roundToPx() }
        val extra = with(density) { room.roundToPx() }
        val outer = with(density) { EdgeGap.roundToPx() }
        val xLimit = (width - keepClear.left - keepClear.right).coerceAtLeast(0) / 4
        val yLimit = (height - keepClear.top - keepClear.bottom - extra).coerceAtLeast(0) / 4
        val pad =
            GridPad(
                left = keepClear.left + minOf(xLimit, if (side == HomeSide.Left) gap else outer),
                top = keepClear.top + minOf(yLimit, outer),
                right = keepClear.right + minOf(xLimit, if (side == HomeSide.Right) gap else outer),
                bottom = keepClear.bottom + extra + minOf(yLimit, if (side == null) gap else outer),
            )
        val window = LocalWindowInfo.current.containerSize
        val windowSize = "${minOf(window.width, window.height)}x${maxOf(window.width, window.height)}"
        val used by remember(slots, itemsOn, layout) {
            derivedStateOf { slots.flatten().flatMap(itemsOn).maxOfOrNull { item -> occupiedRows(item, layout.cell(item.key)) } ?: 0 }
        }
        val cols = layout.columns
        val requestedRows = if (layout.screen.ownColumns) 0 else LauncherStyle.style[Style.ROWS]
        val rowGap = if (turned) gapX else gapY
        val colGap = if (turned) gapY else gapX
        val minimums by remember(layout, widgetState, turned, requestedRows, rowGap) {
            derivedStateOf {
                if (requestedRows == 0 && rowGap == null) emptyList() else layout.androidWidgetKeys.mapNotNull { key ->
                    val span = layout.cell(key)?.h ?: return@mapNotNull null
                    widgetState.widgetSizes[key]?.let { span to it.minimumRowPixels(turned) }
                }
            }
        }
        val colMinimums by remember(layout, widgetState, turned, colGap) {
            derivedStateOf {
                if (colGap == null) emptyList() else layout.androidWidgetKeys.mapNotNull { key ->
                    val span = layout.cell(key)?.w ?: return@mapNotNull null
                    widgetState.widgetSizes[key]?.let { span to it.minimumRowPixels(!turned) }
                }
            }
        }
        val grid =
            remember(width, height, gap, gapX, gapY, pad, cols, turned, windowSize, used, per, requestedRows, minCell, minimums, colMinimums) {
                val portrait = if (turned && requestedRows == 0) layout.portraitRows(windowSize) else null
                Grid(width, height, gap, pad, cols, turned, portrait, used, per, requestedRows, minCell, minimums, gapX, gapY, colMinimums)
            }
        val wide =
            remember(grid, constraints.maxWidth) {
                if (per == 1) grid else Grid(constraints.maxWidth, height, gap, pad, cols, turned, requestedRows = grid.rows,
                    minCell = minCell, requestedGapX = gapX, requestedGapY = gapY)
            }
        if (!turned && requestedRows == 0) SideEffect { layout.setPortraitRows(windowSize, grid.rows) }
        SideEffect {
            onMeasured(
                GridBounds(width - pad.left - pad.right, height - pad.top - pad.bottom, gap, minCell, turned,
                    if (turned) layout.portraitRows(windowSize) else null, gapX, gapY,
                    gapX?.let { grid.gapX }, gapY?.let { grid.gapY }),
                grid.cols, grid.rows,
            )
            widgetState.widgetGrid = grid.widgetGrid
            layout.geometry = grid.widgetGrid
            layout.pageSize = wide.width to wide.height
        }
        val grab = with(density) { 20.dp.roundToPx() }
        val sideGrab = with(density) { 36.dp.roundToPx() }
        val edge = with(density) { 28.dp.roundToPx() }
        val current by rememberUpdatedState(Triple(slots, grid to wide, selected))
        // The gesture below outlives recomposition.
        val lockedNow by rememberUpdatedState(locked)
        val doubleTapNow by rememberUpdatedState(onDoubleTap)
        val doubleTapSlop = with(density) { DoubleTapSlop.toPx() }

        fun placedOn(
            page: Int,
            g: Grid,
        ) = layout.placed(itemsOn(page), g)

        fun pagesAt(
            slot: Int,
            slots: List<List<Int>>,
        ) = slots.getOrElse(slot) { listOf(1) }

        fun gridFor(
            shown: List<Int>,
            grids: Pair<Grid, Grid>,
        ) = if (shown.size == 1 && full(shown[0])) grids.second else grids.first

        fun sideOf(
            key: String?,
            shown: List<Int>,
        ) = if (key == null) -1 else shown.indexOfFirst { page -> itemsOn(page).any { it.key == key } }

        val motionOff = reducedMotion()
        val sheet = rememberFolderView(
            arrange.folder,
            motionOff,
            find = { key -> pagesAt(pager.currentPage, slots).firstNotNullOfOrNull { p -> itemsOn(p).firstOrNull { it.key == key } as? Folder } },
            geometry = { folder ->
                FolderGeometry(constraints.maxWidth, height, grid.cellW, grid.cellH, grid.gapX, folder.apps.size, density, pad, grid.gapY)
            },
        )
        val currentSheet by rememberUpdatedState(sheet)
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(pager) {
                    suspend fun AwaitPointerEventScope.moveDrag(
                        downId: PointerId,
                        start: Offset,
                        item: HomeItem,
                        cell: Cell,
                        from: Int,
                        origin: IntRect,
                        folder: FolderView? = null,
                    ): Boolean {
                        val inFolder = (item as? Shortcut)?.folder != null
                        val hold = start - Offset(origin.left.toFloat(), origin.top.toFloat())
                        val screen = layout.screen
                        val source = layout.cell(item.key)
                        fun targetAt(position: Offset): GridTarget? {
                            val (slots, grids) = current
                            val over = pagesAt(pager.targetPage, slots)
                            val g = gridFor(over, grids)
                            val side = g.side(position)
                            val page = over.getOrNull(side) ?: return null
                            val at = g.local(position, side)
                            val others = placedOn(page, g).filter { it.first.key != item.key }
                            val under = others.lastOrNull { (o, r) -> g.rect(o, r).has(at) }
                            val x = g.colLine(at - hold).coerceIn(0, (g.cols - cell.w).coerceAtLeast(0))
                            val y = g.rowLine(at - hold).coerceIn(0, (g.rows - cell.h).coerceAtLeast(0))
                            return GridTarget(page, g.cols, g.rows, cell.copy(x = x, y = y), others, under)
                        }
                        var proposed: GridTarget? = null
                        var moved = false
                        var position = start
                        var atEdgeSince = 0L
                        val hover = FolderPageHover()
                        var sorting = folder
                        var aim = -1
                        var aimSince = 0L
                        var outSince = 0L
                        while (true) {
                            val waiting = atEdgeSince > 0 || aimSince > 0 || outSince > 0 || hover.waiting || sorting?.pager?.isScrollInProgress == true
                            val event = withTimeoutOrNull(if (waiting) 50L else Long.MAX_VALUE) { awaitPointerEvent(PointerEventPass.Initial) }
                            if (event != null) {
                                val c = event.changes.firstOrNull { it.id == downId } ?: return moved
                                c.consume()
                                position = c.position
                                if (!c.pressed) break
                            }
                            if (!moved && (position - start).getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                arrange.carry = Carry(item, from, cell, hold)
                            }
                            if (!moved) continue
                            arrange.finger = position
                            val now = SystemClock.uptimeMillis()
                            val view = sorting
                            if (view != null) {
                                val fg = view.geometry
                                val page = view.pager.currentPage
                                val next = fg.neighbour(page, position, edge)
                                val turn = hover.turn(next?.minus(page), now, view.pager.isScrollInProgress)
                                if (fg.panel.has(position)) {
                                    outSince = 0L
                                    val apps = (itemsOn(from).firstOrNull { it.key == (item as Shortcut).folder } as? Folder)?.apps.orEmpty()
                                    if (next != null && turn) {
                                        aimSince = 0L
                                        fg.nearest(next, position, apps.size)?.let { to ->
                                            onReorder(item as Shortcut, apps.filter { it.key != item.key }.getOrNull(to)?.key)
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            scope.launch { view.pager.animateScrollToPage(next) }
                                        }
                                        continue
                                    }
                                    if (view.pager.isScrollInProgress || next != null) {
                                        aimSince = 0L
                                        continue
                                    }
                                    val to = fg.nearest(page, position, apps.size) ?: continue
                                    when {
                                        to == apps.indexOfFirst { it.key == item.key } -> aimSince = 0L
                                        to != aim || aimSince == 0L -> aimSince = now
                                        now - aimSince > REORDER_MS -> {
                                            onReorder(item as Shortcut, apps.filter { it.key != item.key }.getOrNull(to)?.key)
                                            aimSince = 0L
                                        }
                                    }
                                    aim = to
                                    continue
                                }
                                aimSince = 0L
                                if (outSince == 0L) outSince = now
                                if (now - outSince <= FOLDER_EXIT_MS) continue
                                arrange.folder = null
                                sorting = null
                                outSince = 0L
                            }
                            val edgeSide = if (position.x < edge) -1 else if (position.x > size.width - edge) 1 else 0
                            when {
                                edgeSide == 0 -> atEdgeSince = 0L
                                atEdgeSince == 0L -> atEdgeSince = now
                                now - atEdgeSince > PAGE_TURN_MS && !pager.isScrollInProgress -> {
                                    val next = pager.currentPage + edgeSide
                                    if (next in 0 until pager.pageCount) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        scope.launch { pager.animateScrollToPage(next) }
                                    }
                                    atEdgeSince = now + PAGE_TURN_MS
                                }
                            }
                            val next = targetAt(position)
                            if (next != proposed) {
                                proposed = next
                                arrange.page = next?.page ?: from
                                arrange.preview = next?.plan(item)
                            }
                        }
                        val proposal = proposed ?: return moved
                        val drop = arrange.preview ?: return moved
                        if (layout.screen != screen || layout.cell(item.key) != source || targetAt(position) != proposal) return moved
                        if (itemsOn(from).none { it.key == item.key || (inFolder && it is Folder && it.apps.any { a -> a.key == item.key }) }) return moved
                        val page = proposal.page
                        val target = drop.partner
                        when {
                            target != null && drop.grouping -> onGroup(item as Shortcut, target)
                            target != null -> {
                                layout.set(target.key, cell)
                                layout.set(item.key, drop.cell)
                                if (page != from) {
                                    onMove(target, from)
                                    onMove(item, page)
                                }
                            }
                            else -> {
                                for ((key, to) in drop.shifted) layout.set(key, to)
                                if (!item.isFace) layout.set(item.key, drop.cell)
                                if (page != from || inFolder) onMove(item, page)
                            }
                        }
                        layout.save()
                        return moved
                    }

                    suspend fun AwaitPointerEventScope.awaitLongPress(
                        downId: PointerId,
                        start: Offset,
                    ) = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == downId } ?: return@withTimeoutOrNull
                            if (c.isConsumed || !c.pressed || (c.position - start).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull
                        }
                    } == null

                    suspend fun AwaitPointerEventScope.trackUntilUp(
                        downId: PointerId,
                        onMove: (Offset) -> Unit = {},
                    ): Offset? {
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == downId } ?: return null
                            c.consume()
                            if (!c.pressed) return c.position
                            onMove(c.position)
                        }
                    }

                    suspend fun AwaitPointerEventScope.awaitPress(
                        downId: PointerId,
                        start: Offset,
                    ): Press {
                        var up = false
                        val held =
                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == downId } ?: return@withTimeoutOrNull
                                    if (c.isConsumed || (c.position - start).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull
                                    if (!c.pressed) {
                                        up = true
                                        return@withTimeoutOrNull
                                    }
                                }
                            } == null
                        if (held) return Press.Held
                        if (!up) return Press.Other
                        val after = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == downId }
                        return if (after != null && !after.isConsumed) Press.Tapped(after.position, after.uptimeMillis) else Press.Other
                    }

                    val doubleTaps = DoubleTaps(viewConfiguration.doubleTapTimeoutMillis, doubleTapSlop)

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val start = down.position
                        if (lockedNow) {
                            doubleTaps.reset()
                            return@awaitEachGesture
                        }
                        val (slots, grids, sel) = current
                        val shown = pagesAt(pager.currentPage, slots)
                        val g = gridFor(shown, grids)
                        val side = g.side(start)
                        val page = shown.getOrElse(side) { shown[0] }
                        val at = g.local(start, side)
                        val placed = if (side < shown.size) placedOn(page, g) else emptyList()

                        val folderView = currentSheet
                        if (folderView == null) arrange.folder = null
                        if (folderView != null) {
                            doubleTaps.reset()
                            if (folderView.closing || folderView.progress.value < 0.94f) {
                                down.consume()
                                trackUntilUp(down.id)
                                return@awaitEachGesture
                            }
                            if (folderView.pager.isScrollInProgress && folderView.geometry.body.has(start)) return@awaitEachGesture
                            val open = folderView.folder
                            val folderPage = open.page
                            val fg = folderView.geometry
                            val hit = fg.indices(folderView.pager.currentPage).firstOrNull { fg.app(it).has(start) }
                            if (open.apps.any { it.key == sel }) {
                                if (arrange.bar?.has(start) == true) return@awaitEachGesture
                                down.consume()
                                if (hit != null && open.apps[hit].key == sel) {
                                    arrange.holding = true
                                    val moved =
                                        try {
                                            moveDrag(down.id, start, open.apps[hit], Cell(0, 0, 1, 1), folderPage, fg.app(hit), folderView)
                                        } finally {
                                            arrange.drop()
                                        }
                                    if (moved) onSelect(null)
                                } else {
                                    onSelect(null)
                                    trackUntilUp(down.id)
                                }
                                return@awaitEachGesture
                            }
                            if (hit == null) {
                                if (fg.pageCount > 1 && fg.body.has(start) && !arrange.naming) return@awaitEachGesture
                                if (fg.header.has(start) && arrange.naming) return@awaitEachGesture
                                down.consume()
                                if (!fg.panel.has(start)) arrange.folder = null
                                trackUntilUp(down.id)?.let { up -> arrange.naming = fg.header.has(start) && fg.header.has(up) }
                                return@awaitEachGesture
                            }
                            if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            arrange.holding = true
                            val moved =
                                try {
                                    moveDrag(down.id, start, open.apps[hit], Cell(0, 0, 1, 1), folderPage, fg.app(hit), folderView)
                                } finally {
                                    arrange.drop()
                                }
                            if (!moved) onSelect(open.apps[hit].key)
                            return@awaitEachGesture
                        }

                        val selSide = sideOf(sel, shown)
                        val selectedItem = shown.getOrNull(selSide)?.let { p -> placedOn(p, g).firstOrNull { it.first.key == sel } }
                        val selAt = g.local(start, selSide.coerceAtLeast(0))
                        if (selectedItem != null && arrange.bar?.has(selAt) == true) return@awaitEachGesture
                        if (selectedItem != null) {
                            doubleTaps.reset()
                            down.consume()
                            val (item, cell) = selectedItem
                            arrange.holding = true
                            try {
                                val rect = g.rect(item, cell)
                                val edges = if (item.resizable) g.edges(edgesAt(rect, selAt, grab, sideGrab)) else Edges(false, false, false, false)
                                when {
                                    edges.any -> {
                                        val spans = widgetState.widgetSizes[item.key]?.let { widgetState.widgetGrid?.fit(it) }
                                        val others = placed.filter { it.first.key != item.key }.map { it.second }
                                        trackUntilUp(down.id) { position ->
                                            val minW = (spans?.minimum ?: item.minSize).first.coerceAtMost(cell.w)
                                            val minH = (spans?.minimum ?: item.minSize).second.coerceAtMost(cell.h)
                                            val p = g.local(position, selSide)
                                            val x0 = if (edges.left) g.colLine(p).coerceAtMost(cell.right - minW) else cell.x
                                            val x1 = if (edges.right) g.colLine(p).coerceAtLeast(cell.x + minW) else cell.right
                                            val y0 = if (edges.top) g.rowLine(p).coerceAtMost(cell.bottom - minH) else cell.y
                                            val y1 = if (edges.bottom) g.rowLine(p).coerceAtLeast(cell.y + minH) else cell.bottom
                                            val proposed = Cell(x0, y0, x1 - x0, y1 - y0)
                                            val next = spans?.resize(cell, proposed) ?: proposed
                                            if (next.x >= 0 && next.y >= 0 && next.right <= g.cols && next.bottom <= g.rows &&
                                                others.none { it.overlaps(next) }
                                            ) layout.set(item.key, next)
                                        }
                                        layout.save()
                                    }
                                    rect.has(selAt) -> moveDrag(down.id, start, item, cell, shown[selSide], g.screen(rect, selSide))
                                    else -> {
                                        onSelect(null)
                                        trackUntilUp(down.id)
                                    }
                                }
                            } finally {
                                arrange.drop()
                            }
                            return@awaitEachGesture
                        }

                        val hit = placed.lastOrNull { (i, c) -> g.rect(i, c).has(at) }
                        if (hit == null || hit.first.isFace) {
                            when (val press = awaitPress(down.id, start)) {
                                is Press.Tapped -> {
                                    if (doubleTaps.tap(down.uptimeMillis, press.upAt, press.at)) doubleTapNow?.invoke()
                                    return@awaitEachGesture
                                }
                                Press.Other -> {
                                    doubleTaps.reset()
                                    return@awaitEachGesture
                                }
                                Press.Held -> doubleTaps.reset()
                            }
                            if (hit == null) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPressEmpty()
                                return@awaitEachGesture
                            }
                            val held = SystemClock.uptimeMillis()
                            withTimeoutOrNull(CLAIM_MS) { while (true) awaitPointerEvent(PointerEventPass.Initial) }
                            if (claims.at < held - viewConfiguration.longPressTimeoutMillis) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPressEmpty()
                            }
                            return@awaitEachGesture
                        }
                        doubleTaps.reset()
                        if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(hit.first.key)
                        arrange.holding = true
                        val moved =
                            try {
                                moveDrag(down.id, start, hit.first, hit.second, page, g.screen(g.rect(hit.first, hit.second), side))
                            } finally {
                                arrange.drop()
                            }
                        if (moved) onSelect(null)
                    }
                },
        ) {
            CompositionLocalProvider(LocalLongPressClaim provides claims) {
                val homeCovered = LocalHomeCovered.current
                val made = remember(pager) { TilesMadeOutOfSight() }
                LaunchedEffect(pager, made) {
                    snapshotFlow {
                        if (pager.isScrollInProgress) return@snapshotFlow null
                        nearestFirst(pager.currentPage, latestSlots.size, PAGES_KEPT_EITHER_SIDE).flatMap { latestSlots[it] }.flatMap(latestItemsOn).map { it.key }
                    }.collectLatest { near ->
                        if (near == null) return@collectLatest
                        made.keepOnly(near.toSet())
                        for (key in near) {
                            if (key in made) continue
                            withFrameNanos { }
                            made.make(key)
                        }
                    }
                }
                curl.on = pagesCurl(LauncherStyle.pageTurn, motionOff)
                curl.isSpread = { index -> (slots.getOrNull(index)?.size ?: 1) == 2 }
                curl.backColor = Palette.background
                val view = LocalView.current
                LaunchedEffect(curl, view) { curl.run { view.display?.refreshRate } }
                val curlOver = remember(curl, curl.on) { curl.over() }
                val flatFling = PagerDefaults.flingBehavior(pager)
                val curlFling = remember(curl, flatFling) { CurlFling(curl, flatFling) }
                HorizontalPager(
                    pager,
                    Modifier.fillMaxSize().folderBackdrop(sheet, motionOff).then(curlOver),
                    beyondViewportPageCount = PAGES_KEPT_EITHER_SIDE,
                    flingBehavior = if (curl.on) curlFling else flatFling,
                    key = { slots.getOrNull(it)?.first() ?: -it },
                    userScrollEnabled = !locked && sheet == null,
                ) { slot ->
                    val shown = pagesAt(slot, slots)
                    val g = gridFor(shown, grid to wide)
                    val covered = remember(homeCovered, pager, slot) { { homeCovered() || pager.layoutInfo.visiblePagesInfo.none { it.index == slot } } }
                    val inSight by remember(pager, slot) { derivedStateOf { pager.layoutInfo.visiblePagesInfo.let { v -> v.isEmpty() && slot == pager.currentPage || v.any { it.index == slot } } } }
                    LaunchedEffect(inSight, shown) { if (inSight) shown.flatMap(itemsOn).forEach { made.make(it.key) } }
                    CompositionLocalProvider(LocalHomeCovered provides covered) {
                        // Compose sent the first arrow on home to the first page made, which needn't be the one showing.
                        Row(Modifier.fillMaxSize().then(curl.slot(slot)).focusProperties { onEnter = { if (slot != pager.currentPage) cancelFocusChange() } }.focusGroup()) {
                            for (page in shown) {
                                Box(Modifier.width(with(density) { g.width.toDp() }).fillMaxHeight()) {
                                    TiledPage(page, itemsOn(page), { inSight || it in made }, layout, g, arrange, selected, tile, actions, onNoRoom, feed, invite)
                                }
                            }
                        }
                    }
                }
            }

            if (sheet != null) {
                val openFolder = sheet.folder
                val sideIndex = pagesAt(pager.currentPage, slots).indexOf(openFolder.page).coerceAtLeast(0)
                val origin = layout.cell(openFolder.key)?.let { grid.screen(grid.rect(grid.fit(it, openFolder)), sideIndex) }
                FolderPanel(
                    sheet,
                    origin,
                    render,
                    arrange.carry?.item?.key,
                    selected = selected.takeIf { !arrange.holding },
                    actions = actions,
                    onBar = { arrange.bar = it },
                    naming = arrange.naming && !sheet.closing,
                    onName = { onRenameFolder(openFolder, it) },
                    onNamed = { arrange.naming = false },
                )
            }

            arrange.carry?.let { carry ->
                val r = grid.rect(carry.item, carry.cell)
                androidx.compose.runtime.key(carry.item.key) {
                    tile(
                        carry.item,
                        Modifier
                            .offset {
                                val at = arrange.finger - carry.grab
                                IntOffset(at.x.roundToInt(), at.y.roundToInt())
                            }
                            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                            .zIndex(5f)
                            .graphicsLayer {
                                scaleX = 0.96f
                                scaleY = 0.96f
                                alpha = 0.85f
                            },
                        true,
                    )
                }
            }
        }
    }
}

@Composable
private fun DropPreview(
    page: Int,
    grid: Grid,
    arrange: Arrange,
) {
    if (arrange.page != page) return
    val preview = arrange.preview ?: return
    val density = LocalDensity.current
    val r = grid.rect(preview.cell)
    Box(
        Modifier
            .offset { IntOffset(r.left, r.top) }
            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
            .frame(2.dp, Palette.accent, Palette.accent.copy(alpha = if (preview.grouping) 0.35f else 0.12f)),
    )
}

private const val CLAIM_MS = 100L

private val DoubleTapSlop = 100.dp

private const val PAGE_TURN_MS = 600L

/** Launcher3's REORDER_DELAY. */
private const val REORDER_MS = 250L

/** Launcher3's ON_EXIT_CLOSE_DELAY. */
private const val FOLDER_EXIT_MS = 400L

@Composable
private fun TiledPage(
    page: Int,
    items: List<HomeItem>,
    shown: (String) -> Boolean,
    layout: WidgetLayout,
    grid: Grid,
    arrange: Arrange,
    selected: String?,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onNoRoom: (HomeItem) -> Unit,
    feed: @Composable (Int) -> Unit,
    invite: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val carried = arrange.carry?.item?.key
    val unplaced = items.filter { layout.cell(it.key) == null }.map { it.key }
    LaunchedEffect(items.map { it.key }, unplaced, grid.cols, grid.rows) {
        layout.place(items, grid.cols, grid.rows).forEach(onNoRoom)
    }
    Box(Modifier.fillMaxSize()) {
        val faceSelected = items.any { it.key == selected && it.isFace }
        if ((selected != null && !faceSelected) || (carried != null && arrange.folder == null)) {
            Canvas(Modifier.fillMaxSize()) {
                for (x in 0 until grid.cols) {
                    for (y in 0 until grid.rows) {
                        val r = grid.rect(Cell(x, y, 1, 1))
                        drawRect(
                            Palette.border.copy(alpha = 0.35f),
                            topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                            size = androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                }
            }
        }
        if (isFacePage(page) && carried == null && items.isEmpty()) {
            feed(page)
        } else if (items.none { it.key != carried } && (carried != null || LauncherStyle.emptyPageRight || page == 1)) {
            if (carried == null && !isFacePage(page)) {
                invite()
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BasicText(
                        stringResource(if (isFacePage(page) && arrange.carry?.item?.isFace != true) R.string.home_drop_face_only else R.string.home_drop_here),
                        Modifier.background(Palette.background.copy(alpha = 0.8f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = Mono,
                    )
                }
            }
        }
        if (carried != null) DropPreview(page, grid, arrange)
        val preview = if (carried != null && arrange.page == page) arrange.preview else null
        val placed = layout.placed(items, grid)
        for ((item, cell) in placed) {
            if (item.key == carried || !shown(item.key)) continue
            val rect = grid.rect(item, preview?.shifted?.get(item.key) ?: cell)
            androidx.compose.runtime.key(item.key) {
                render(
                    item,
                    Modifier
                        .offset { IntOffset(rect.left, rect.top) }
                        .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
                    selected == item.key || preview?.partner?.key == item.key,
                )
            }
        }
        val (sel, selCell) = placed.firstOrNull { it.first.key == selected } ?: (null to null)
        if (sel != null && selCell != null && carried == null) {
            val r = grid.rect(sel, selCell)
            val handle = with(density) { 14.dp.roundToPx() }
            if (sel.resizable) {
                Canvas(Modifier.fillMaxSize().zIndex(2f)) {
                    drawRect(
                        Palette.accent,
                        topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                        size = androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()),
                        style = Stroke(3.dp.toPx()),
                    )
                    for (p in listOf(
                        Offset(r.center.x.toFloat(), r.top.toFloat()),
                        Offset(r.center.x.toFloat(), r.bottom.toFloat()),
                        Offset(r.left.toFloat(), r.center.y.toFloat()),
                        Offset(r.right.toFloat(), r.center.y.toFloat()),
                    )) {
                        drawCircle(Palette.background, handle / 2f + 2.dp.toPx(), p)
                        drawCircle(Palette.accent, handle / 2f, p)
                    }
                }
                // Android honours at most 200dp of back gesture exclusion per edge.
                val zoneW = with(density) { 48.dp.roundToPx() }
                val zoneH = minOf(r.height, with(density) { 160.dp.roundToPx() })
                for (x in listOf(r.left, r.right)) {
                    Box(
                        Modifier
                            .offset { IntOffset(x - zoneW / 2, r.center.y - zoneH / 2) }
                            .size(with(density) { zoneW.toDp() }, with(density) { zoneH.toDp() })
                            .systemGestureExclusion(),
                    )
                }
            }
            if (!arrange.holding) {
                val barGap = with(density) { 8.dp.roundToPx() }
                val inset = with(density) { 28.dp.roundToPx() }
                DisposableEffect(Unit) { onDispose { arrange.bar = null } }
                Box(
                    Modifier
                        .zIndex(3f)
                        .layout { measurable, constraints ->
                            val space = grid.actionSpace
                            val bar = measurable.measure(constraints.copy(
                                minWidth = 0, maxWidth = minOf(space.width, constraints.maxWidth),
                                minHeight = 0, maxHeight = minOf(space.height, constraints.maxHeight),
                            ))
                            val rect = grid.actionRect(r, IntSize(bar.width, bar.height), barGap, inset)
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                arrange.bar = rect
                                bar.place(rect.left, rect.top)
                            }
                        },
                ) { actions(sel) }
            }
        }
    }
}

/**
 * Compose's pager keeps pages it scrolled away from for reuse with their nodes deactivated, which detaches the tile's
 * modifier node.
 */
private class MovableTile(
    render: @Composable (MovableTile, HomeItem, Modifier, Boolean) -> Unit,
) {
    val content = movableContentOf { item: HomeItem, modifier: Modifier, selected: Boolean -> render(this, item, modifier, selected) }

    var node: Modifier.Node? = null

    val setAside get() = node?.isAttached == false
}

private class TileAttached(
    private val tile: MovableTile,
) : ModifierNodeElement<Modifier.Node>() {
    override fun create() = object : Modifier.Node() {}.also { tile.node = it }

    override fun update(node: Modifier.Node) {
        tile.node = node
    }

    override fun equals(other: Any?) = other is TileAttached && other.tile === tile

    override fun hashCode() = System.identityHashCode(tile)
}
