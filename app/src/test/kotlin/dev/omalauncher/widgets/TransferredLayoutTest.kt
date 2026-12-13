package dev.omalauncher.widgets

import org.junit.Assert.*
import org.junit.Test

class TransferredLayoutTest {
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
