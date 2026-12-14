package dev.omalauncher.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.settings.homeIconCells
import dev.omalauncher.widgets.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeIconSizeTest {
    private val home = Style.HOME_ICONS

    @Test fun fixedSizeSurvivesSavingAndAutoRestoresThePreviousPercentage() {
        val style = Style().with(home.scale, 50).with(Style.HOME_ICON_DP, 56).with(Style.HOME_ICON_PAD, 8)
        val decoded = StyleFile.decode(Toml.parse(Toml.write(StyleFile.encode(emptyMap(), style))))
        assertTrue(decoded.problems.isEmpty())
        assertEquals(style, decoded.style)
        assertEquals(IconLayout(56.dp, true), home.fit(style, 80.dp, 96.dp, 18.dp))
        assertEquals(IconLayout(56.dp, true), home.fit(style, 80.dp, 96.dp, 18.dp, bare = true))
        assertEquals(IconLayout(34.dp, true), home.fit(style.with(Style.HOME_ICON_DP, 0), 80.dp, 110.dp, 18.dp))
        assertEquals(IconLayout(40.dp, false), Style.DOCK_ICONS.fit(style, 56.dp, 56.dp, 17.dp, base = 40.dp))
        assertEquals(IconLayout(32.dp, false), Style.STUDIO_ICONS.fit(style, 40.dp, 40.dp, 17.dp, base = 32.dp))
    }

    @Test fun fixedIconsRespectLabelsAndTheActualCellInPortraitAndLandscape() {
        val style = Style().with(Style.HOME_ICON_DP, 96).with(home.labels, "on")
        assertEquals(IconLayout(52.dp, true), home.fit(style, 90.dp, 70.dp, 18.dp))
        assertEquals(IconLayout(34.dp, true), home.fit(style, 34.dp, 96.dp, 18.dp))
        assertEquals(IconLayout(25.dp, false), home.fit(style, 80.dp, 25.dp, 18.dp))
        assertEquals(IconLayout(79.dp, false), home.fit(style.with(home.labels, "off"), 90.dp, 79.dp, 18.dp))
    }

    @Test fun paddingConvertsDpOncePreservesDefaultAndNeverUsesTheWholeCell() {
        val density = Density(2.5f)
        val style = Style()
        val padded = style.with(Style.HOME_ICON_PAD, 16)
        with(density) {
            assertEquals(0, homeIconInset(160, 240, style.with(Style.HOME_ICON_PAD, 0)))
            assertEquals(40, homeIconInset(160, 240, padded))
            for (width in 1..220) {
                assertEquals(iconInset(width, 240, 10), homeIconInset(width, 240, style))
                assertTrue(homeIconInset(240, width, padded) * 2 < width)
            }
        }
    }

    @Test fun previewUsesTheActualPhysicalRowAndPreservesRounding() {
        for (turned in listOf(false, true)) {
            val bounds = GridBounds(1093, 2101, 21, 40, turned, null)
            val measured = MeasuredGrid(bounds, 6, 15)
            val cells = measured.homeIconCells()
            val grid = bounds.grid(6, 15, 0)
            assertEquals(4, cells.size)
            for ((i, rect) in cells.withIndex()) {
                assertEquals(grid.rect(if (turned) Cell(0, i, 1, 1) else Cell(i, 0, 1, 1)), rect)
                if (i > 0) assertEquals(21, rect.left - cells[i - 1].right)
            }
        }
    }

    @Test fun reflowFromSixByFifteenToFourBySixMakesRoomForAFixedShortcut() {
        val style = Style().with(Style.HOME_ICON_DP, 56)
        val density = Density(1.5f)
        fun size(columns: Int, rows: Int) = with(density) {
            val bounds = GridBounds(545, 996, 15, 24, false, null)
            val cell = MeasuredGrid(bounds, columns, rows).homeIconCells().first()
            val pads = 2 * homeIconInset(cell.width, cell.height, style)
            home.fit(style, (cell.width - pads).toDp(), (cell.height - pads).toDp(), 18.dp).size
        }
        assertTrue(size(6, 15) < 30.dp)
        assertEquals(56.dp, size(4, 6))
    }
}
