package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePlacementTest {
    private val metrics = HomeGridMetrics(Screen.MAIN, 4, 4, Triple(100f, 100f, 0), false, FaceViewport(12, 20, 400, 400, 1f))

    @Test fun anOmittedWidgetStillOccupiesItsCellAfterImport() {
        val saved = listOf(HomePlacement("appwidget:42", 1, Cell(0, 0, 1, 1)), HomePlacement("notes.owl", 1, Cell(1, 0, 1, 1)))
        val edited = listOf(HomePlacement("notes.owl", 1, Cell(0, 0, 1, 1)))
        assertEquals(listOf(HomePlacementConflict("notes.owl", "appwidget:42")), homePlacementConflicts(saved, edited, null))
    }

    @Test fun aCellCanSwapWithAnotherEditedTileOrBeReusedOnAnotherPage() {
        val a = HomePlacement("appwidget:42", 1, Cell(0, 0, 1, 1))
        val b = HomePlacement("notes.owl", 1, Cell(1, 0, 1, 1))
        assertTrue(homePlacementConflicts(listOf(a, b), listOf(a.copy(cell = b.cell), b.copy(cell = a.cell)), null).isEmpty())
        assertTrue(homePlacementConflicts(listOf(a, b), listOf(b.copy(page = 2, cell = a.cell)), null).isEmpty())
    }

    @Test fun aFreeFrameCannotCoverAnEditedOrAnOmittedGridLayer() {
        val layer = HomePlacement("appwidget:42", 0, Cell(0, 0, 1, 1))
        val frame = HomePlacement("appwidget:43", 0, frame = frame("100%", "100%", "0dp", "0dp"))
        val conflict = listOf(HomePlacementConflict("appwidget:43", "appwidget:42"))
        assertEquals(conflict, homePlacementConflicts(listOf(layer), listOf(frame), metrics))
        assertEquals(conflict, homePlacementConflicts(emptyList(), listOf(frame, layer), metrics))
    }

    @Test fun aFreeFrameCannotCoverAnotherFrameButAdjacentFramesFit() {
        val left = HomePlacement("appwidget:42", 0, frame = frame("50%", "50%", "0dp", "0dp"))
        val right = HomePlacement("appwidget:43", 0, frame = frame("50%", "50%", "right", "0dp"))
        assertTrue(homePlacementConflicts(listOf(left), listOf(right), metrics).isEmpty())
        val wider = right.copy(frame = frame("51%", "50%", "right", "0dp"))
        assertEquals(listOf(HomePlacementConflict("appwidget:43", "appwidget:42")), homePlacementConflicts(listOf(left), listOf(wider), metrics))
    }

    @Test fun aMixedPlacementWithoutScreenGeometryRequestsMeasurement() {
        val frame = HomePlacement("appwidget:42", 0, frame = frame("80dp", "40dp", "right", "bottom"))
        val grid = HomePlacement("appwidget:43", 0, Cell(3, 3, 1, 1))
        assertEquals(listOf(HomePlacementConflict("appwidget:43", "appwidget:42", needsMeasurement = true)), homePlacementConflicts(listOf(frame), listOf(grid), null))
        assertTrue(homePlacementConflicts(emptyList(), listOf(frame), null).isEmpty())
    }

    @Test fun aViewportConflictAlreadyInTheSavedLayoutDoesNotBlockAnUnrelatedEdit() {
        val a = HomePlacement("appwidget:42", 0, frame = frame("160dp", "40dp", "0dp", "0dp"))
        val b = HomePlacement("appwidget:43", 0, frame = frame("160dp", "40dp", "right", "0dp"))
        val small = metrics.copy(geometry = Triple(50f, 100f, 0), viewport = FaceViewport(12, 20, 200, 400, 1f))
        val grid = HomePlacement("appwidget:44", 0, Cell(3, 3, 1, 1))
        assertTrue(homePlacementConflicts(listOf(a, b), listOf(a, b, grid), small).isEmpty())
        assertTrue(homePlacementConflicts(listOf(a, b), listOf(a.copy(page = 2), b.copy(page = 2)), small).isEmpty())
        assertEquals(listOf(HomePlacementConflict("appwidget:43", "appwidget:42")), homePlacementConflicts(listOf(a), listOf(b), small))
    }

    @Test fun validationUsesTheRowsThatTheEditWouldCreate() {
        val layer = HomePlacement("appwidget:42", 0, Cell(0, 3, 1, 1))
        val frame = HomePlacement("appwidget:43", 0, frame = frame("100%", "20%", "0dp", "bottom"))
        val tallerPage = HomePlacement("notes.owl", 1, Cell(0, 7, 1, 1))
        assertEquals(listOf(HomePlacementConflict("appwidget:43", "appwidget:42")), homePlacementConflicts(listOf(layer), listOf(frame), metrics))
        assertTrue(homePlacementConflicts(listOf(layer), listOf(frame, tallerPage), metrics).isEmpty())
        val taller = metrics.withUsedRows(8)
        assertEquals(listOf(HomePlacementConflict("appwidget:43", "appwidget:42")), homePlacementConflicts(listOf(layer, tallerPage), listOf(frame, tallerPage.copy(cell = Cell(0, 1, 1, 1))), taller))
    }

    @Test fun changingRowsOnAnotherPageDoesNotIntroduceAnOverlapBetweenOmittedLayers() {
        val layer = HomePlacement("appwidget:42", 0, Cell(0, 3, 1, 1))
        val frame = HomePlacement("appwidget:43", 0, frame = frame("100%", "20%", "0dp", "40%"))
        val tallerPage = HomePlacement("notes.owl", 1, Cell(0, 7, 1, 1))
        assertEquals(listOf(HomePlacementConflict("appwidget:42", "appwidget:43", fromRowChange = true)), homePlacementConflicts(listOf(layer, frame), listOf(tallerPage), metrics))

        val covering = frame.copy(frame = frame("100%", "100%", "0dp", "0dp"))
        assertTrue(homePlacementConflicts(listOf(layer, covering), listOf(tallerPage), metrics).isEmpty())
    }

    @Test fun droppingAnOmittedAppCanShrinkTheRowsOnAnotherPage() {
        val layer = HomePlacement("appwidget:42", 0, Cell(0, 3, 1, 1))
        val frame = HomePlacement("appwidget:43", 0, frame = frame("100%", "20%", "0dp", "bottom"))
        val app = HomePlacement("app:clock", 1, Cell(0, 7, 1, 1))
        val before = listOf(layer, frame, app)
        assertEquals(listOf(HomePlacementConflict("appwidget:42", "appwidget:43", fromRowChange = true)),
            homePlacementConflicts(before, emptyList(), metrics, removed = setOf(app.key)))
        assertTrue(homePlacementConflicts(before, emptyList(), metrics, removed = setOf(app.key), fixedUsedRows = 8).isEmpty())
    }

    private fun frame(vararg words: String) = requireNotNull(FaceFrame.parse(words.toList()))
}
