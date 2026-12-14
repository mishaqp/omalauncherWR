package dev.omalauncher.widgets

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.theme.withPageDesign
import org.junit.Assert.*
import org.junit.Test

class TransferredLayoutTest {
    @Test fun droppingAppOnlyPagesTransfersTheRemainingGridAndWallpaperTogether() {
        val missing = TilePage(listOf(AppTile("app:missing")))
        val wide = TilePage(listOf(AppTile("app:installed", Cell(8, 0, 1, 1))))
        val face = FacePage("toji.owl")
        val layout = HomeLayout(6, listOf(face, missing, wide, missing))
        val design = PageDesign("Wide", "a".repeat(64), 9, 6)
        val original = Style().with(Style.HOME_PAGE, 2).withPageDesign(1, PageDesign("Old"))
            .withPageDesign(2, design).withPageDesign(3, PageDesign("Also old"))
        val (kept, style) = layout.transferred(original) { it == "app:installed" }
        assertEquals(listOf(face, wide), kept.pages)
        assertEquals(Style().withPageDesign(1, design), style)
        assertEquals(original, layout.transferred(original) { true }.second)
        assertEquals(Style(), layout.transferred(original) { false }.second)
    }

    @Test fun missingAppsDoNotDropTheOtherPagesOrCreateEmptyFolders() {
        val cell = Cell(1, 0, 1, 1)
        val face = FacePage("toji.owl")
        val tile = WidgetTile("music.owl", null)
        val folder = FolderTile("Social", listOf("app:chat", "app:old"), cell)
        val missing = TilePage(listOf(AppTile("app:old2", null)))
        val layout = HomeLayout(6, listOf(face, missing, TilePage(listOf(tile, folder))))
        assertEquals(layout, layout.withInstalledApps { true })
        assertEquals(listOf(face, TilePage(listOf(tile, AppTile("app:chat", cell)))), layout.withInstalledApps { it == "app:chat" }.pages)
        assertEquals(listOf(face, TilePage(listOf(tile))), layout.withInstalledApps { false }.pages)
    }
}
