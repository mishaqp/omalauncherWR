package dev.omalauncher.widgets

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridReflowTest {
    private fun fixed(w: Int, h: Int) = GridLimit(w to h, w to h, w to h)
    private fun apps(count: Int, prefix: String = "app") = List(count) { AppTile("$prefix:$it") }
    private fun grid(tiles: List<Tile>) = HomeLayout(4, listOf(TilePage(tiles)))
    private val weather = AndroidWidgetTile("native:12345678-0000-0000-0000-000000000001", "org.weather/.Day", 14)

    @Test fun shrinkingFifteenRowsKeepsTheWidgetAndFourIconsTogether() {
        val tall = weather.copy(cell = Cell(0, 0, 4, 14))
        val icons = apps(4).mapIndexed { x, app -> app.copy(cell = Cell(x, 14, 1, 1)) }
        val source = grid(icons + tall)
        val result = requireNotNull(reflowGrid(source, 4, 4, mapOf(tall to GridLimit(2 to 2, 4 to 14, 4 to 14))))
        assertEquals(grid(listOf(tall.copy(cell = Cell(0, 0, 4, 3))) +
            icons.mapIndexed { x, app -> app.copy(cell = Cell(x, 3, 1, 1)) }), result)
        assertEquals(14, tall.cell!!.h)
    }

    @Test fun keepsLegalAnchorsAndSortsByActualPosition() {
        val clock = WidgetTile("clock.owl", Cell(1, 1, 2, 3))
        val right = AppTile("app:mail", Cell(3, 0, 3, 2))
        val folder = FolderTile("Work", listOf("app:x", "app:y"), Cell(0, 0, 1, 1))
        val other = FolderTile("Work", listOf("app:a", "app:b"), Cell(0, 3, 1, 1))
        val source = grid(listOf(other, clock, right, folder))
        val result = reflowGrid(source, 8, 6, mapOf(clock to GridLimit(1 to 1, 3 to 2, 4 to 4)))
        assertEquals(HomeLayout(8, listOf(TilePage(listOf(folder, right.copy(cell = Cell(3, 0, 1, 1)), clock, other)))), result)
    }

    @Test fun alreadyFittingPagesRemainIdenticalEvenWhenPreferredSizesDiffer() {
        val meter = WidgetTile("meter.owl", Cell(0, 1, 3, 1))
        val native = weather.copy(cell = Cell(2, 2, 2, 2))
        val page = TilePage(listOf(AppTile("app:clock", Cell(1, 0, 1, 1)), meter, native))
        val source = HomeLayout(4, listOf(FacePage("left.owl"), page, TilePage(emptyList()), FacePage("right.owl")))
        val limit = GridLimit(1 to 1, 2 to 3, 4 to 4)
        assertEquals(source, reflowGrid(source, 4, 4, mapOf(meter to limit, native to limit)))
    }

    @Test fun removingAColumnKeepsTheUsersWidgetSizeWhenOnlyItsPositionMustChange() {
        val native = weather.copy(cell = Cell(4, 0, 2, 2))
        val icon = AppTile("mail", Cell(3, 3, 1, 1))
        val source = HomeLayout(6, listOf(TilePage(listOf(native, icon))))
        val limit = GridLimit(1 to 1, 4 to 4, 4 to 4)
        val moved = native.copy(cell = Cell(0, 0, 2, 2))
        assertEquals(grid(listOf(moved, icon)), reflowGrid(source, 4, 4, mapOf(native to limit)))
    }

    @Test fun compactingFourWidgetsAndThreeIconsFitsInFourRows() {
        val forecast = WidgetTile("forecast.owl", Cell(0, 0, 2, 5))
        val native = weather.copy(cell = Cell(0, 7, 3, 3))
        val system = WidgetTile("system.owl", Cell(0, 11, 4, 2))
        val timer = WidgetTile("timer.owl", Cell(0, 13, 3, 2))
        val source = grid(listOf(forecast, AppTile("phone", Cell(2, 0, 1, 1)), AppTile("settings", Cell(3, 0, 1, 1)),
            AppTile("store", Cell(2, 6, 1, 1)), native, system, timer))
        val result = requireNotNull(reflowGrid(source, 4, 4, mapOf(
            forecast to GridLimit(2 to 2, 2 to 5, 4 to 4),
            native to GridLimit(1 to 1, 3 to 3, 4 to 4),
            system to GridLimit(3 to 1, 4 to 2, 4 to 4),
            timer to GridLimit(2 to 1, 3 to 2, 4 to 4),
        )))
        checkLayout(source, result, 4)
        assertEquals(1, result.pages.size)
    }

    @Test fun missingPositionsAndInvalidWidgetSizesUseTheConstrainedPreference() {
        val big = WidgetTile("calendar.owl", Cell(0, 0, 4, 3))
        val small = weather.copy(cell = Cell(2, 3, 1, 1))
        val source = grid(listOf(small, big, AppTile("app:mail")))
        val result = requireNotNull(reflowGrid(source, 4, 4, mapOf(
            big to GridLimit(1 to 1, 6 to 3, 2 to 3),
            small to GridLimit(2 to 2, 1 to 1, 4 to 4),
        )))
        val tiles = (result.pages.single() as TilePage).tiles
        assertEquals(2 to 3, tiles.filterIsInstance<WidgetTile>().single().cell!!.let { it.w to it.h })
        assertEquals(2 to 2, tiles.filterIsInstance<AndroidWidgetTile>().single().cell!!.let { it.w to it.h })
        assertEquals(3, tiles.size)
    }

    @Test fun scatteredIconsGiveWayToAWidgetThatNeedsContiguousSpace() {
        val icons = apps(4).mapIndexed { i, app -> app.copy(cell = Cell(i % 2 * 2 + 1, i / 2 * 2 + 1, 1, 1)) }
        val source = grid(icons + weather)
        val result = requireNotNull(reflowGrid(source, 4, 4, mapOf(weather to fixed(3, 4))))
        checkLayout(source, result, 4)
        assertEquals(1, result.pages.size)
    }

    @Test fun revisitsAnEarlierSpotWhenLongWidgetsOnlyFitAroundTheEdges() {
        val bars = List(4) { WidgetTile("$it.owl") }
        val limits = mapOf<Tile, GridLimit>(
            bars[0] to fixed(1, 3), bars[1] to fixed(1, 3),
            bars[2] to fixed(3, 1), bars[3] to fixed(3, 1),
        )
        val source = grid(bars + apps(4))
        val result = requireNotNull(reflowGrid(source, 4, 4, limits))
        assertEquals(1, result.pages.size)
        checkLayout(source, result, 4)
    }

    @Test fun shrinkingTwoFlexibleWidgetsDoesNotDisplaceTheOtherIconsToANewPage() {
        val clock = WidgetTile("clock.owl")
        val size = GridLimit(2 to 2, 4 to 3, 4 to 4)
        val source = grid(apps(8) + listOf(clock, weather))
        val result = requireNotNull(reflowGrid(source, 4, 4, mapOf(clock to size, weather to size)))
        checkLayout(source, result, 4)
        val tiles = (result.pages.single() as TilePage).tiles
        assertEquals(2, tiles.count { it.cell!!.w == 2 && it.cell!!.h == 2 })
    }

    @Test fun overflowGoesAfterAllOriginalPagesAndNeverMixesTheirContents() {
        val face = FacePage("wall.owl")
        val end = FacePage("end.owl")
        val left = TilePage(apps(17, "left"))
        val right = TilePage(apps(18, "right"))
        val source = HomeLayout(6, listOf(face, left, end, right))
        val result = requireNotNull(reflowGrid(source, 4, 4, emptyMap()))
        checkLayout(source, result, 4)
        assertEquals(6, result.pages.size)
        assertEquals(face, result.pages[0])
        assertEquals(end, result.pages[2])
        assertEquals(listOf(16, 16, 1, 2), result.pages.filterIsInstance<TilePage>().map { it.tiles.size })
        for (index in listOf(1, 3, 4, 5)) {
            val prefix = if (index == 1 || index == 4) "left:" else "right:"
            assertTrue((result.pages[index] as TilePage).tiles.all { (it as AppTile).app.startsWith(prefix) })
        }
    }

    @Test fun failsClosedOnImpossibleOrUnknownWidgetDimensionsAndDuplicates() {
        val source = grid(listOf(weather))
        assertNull(reflowGrid(source, 4, 4, emptyMap()))
        assertNull(reflowGrid(grid(listOf(WidgetTile("clock.owl"))), 4, 4, emptyMap()))
        for (limit in listOf(fixed(5, 1), fixed(1, 5), fixed(0, 2), fixed(1, -1), GridLimit(2 to 2, 2 to 2, 1 to 2))) {
            assertNull(reflowGrid(source, 4, 4, mapOf(weather to limit)))
        }
        assertNull(reflowGrid(grid(listOf(AppTile("mail"), FolderTile(null, listOf("a", "mail")))), 4, 4, emptyMap()))
        assertNull(reflowGrid(grid(listOf(weather, weather)), 4, 4, mapOf(weather to fixed(2, 2))))
        assertNull(reflowGrid(HomeLayout(6, listOf(FacePage("a.owl"), FacePage("a.owl"))), 4, 4, emptyMap()))
        assertNull(reflowGrid(source, Int.MAX_VALUE, 4, mapOf(weather to fixed(1, 1))))
        assertNull(reflowGrid(source, 4, 0, mapOf(weather to fixed(1, 1))))
    }

    @Test fun respectsThePageCapIncludingFacesAndAppendedPages() {
        val faces = List(127) { FacePage("$it.owl") }
        val source = HomeLayout(4, faces + TilePage(apps(17)))
        assertNull(reflowGrid(source, 4, 4, emptyMap()))
        val fits = source.copy(pages = source.pages.drop(1))
        assertEquals(128, reflowGrid(fits, 4, 4, emptyMap())?.pages?.size)
    }

    @Test fun mixedPagesPreserveTheInventoryAndAreDeterministic() {
        val random = Random(4102)
        repeat(100) {
            val columns = random.nextInt(4, 13)
            val rows = random.nextInt(4, 21)
            val widgets = List(8) { WidgetTile("$it.owl", Cell(random.nextInt(4), random.nextInt(20), 1, 1)) }
            val limits: Map<Tile, GridLimit> = widgets.associateWith {
                val minimum = random.nextInt(1, 4) to random.nextInt(1, 4)
                GridLimit(minimum, 4 to 4, 5 to 5)
            }
            val source = grid((apps(random.nextInt(50)) + widgets).shuffled(random))
            val result = requireNotNull(reflowGrid(source, columns, rows, limits))
            assertEquals(columns, result.columns)
            checkLayout(source, result, rows)
            assertEquals(result, reflowGrid(source, columns, rows, limits))
            for (widget in result.pages.filterIsInstance<TilePage>().flatMap { it.tiles }.filterIsInstance<WidgetTile>()) {
                val limit = limits.getValue(widgets.first { it.file == widget.file })
                val cell = requireNotNull(widget.cell)
                assertTrue(cell.w in limit.minimum.first..limit.maximum.first && cell.h in limit.minimum.second..limit.maximum.second)
            }
        }
    }

    private fun checkLayout(source: HomeLayout, result: HomeLayout, rows: Int) {
        fun HomeLayout.inventory() = pages.filterIsInstance<TilePage>().flatMap { page ->
            page.tiles.map { tile -> when (tile) {
                is AppTile -> tile.copy(cell = null)
                is FolderTile -> tile.copy(cell = null)
                is WidgetTile -> tile.copy(cell = null)
                is AndroidWidgetTile -> tile.copy(cell = null)
            } }
        }.groupingBy { it }.eachCount()
        assertEquals(source.inventory(), result.inventory())
        for (page in result.pages.filterIsInstance<TilePage>()) {
            val cells = page.tiles.map { requireNotNull(it.cell) }
            assertEquals(cells.sortedWith(compareBy({ it.y }, { it.x })), cells)
            for ((i, c) in cells.withIndex()) {
                assertTrue(c.x >= 0 && c.y >= 0 && c.right <= result.columns && c.bottom <= rows)
                assertTrue(cells.take(i).none(c::overlaps))
            }
        }
    }
}
