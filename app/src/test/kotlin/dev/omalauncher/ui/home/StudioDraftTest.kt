package dev.omalauncher.ui.home

import dev.omalauncher.R
import org.junit.Assert.*
import org.junit.Test

class StudioDraftTest {
    private val area = StudioArea(1220, 2480, 3f)
    private val first = StudioPin("a:pkg/.Main", .3f, .4f, 48, 70, true)
    private val second = StudioPin("l:other", .7f, .7f)
    private val base = StudioRecord(StudioLayout(listOf(first, second)))
    private val draft = StudioDraft(base, first.key)

    @Test fun replacePreservesPositionAndAppearanceAndCanBeUndone() {
        draft.replacing = true
        draft.pick("o:news.owl", area, false)
        val changed = first.copy(key = "o:news.owl")
        assertEquals(changed, draft.pin)
        assertEquals(listOf(changed, second), draft.layout.pins)
        assertEquals(base.current, draft.history.undo().current)
    }

    @Test fun duplicateAndFullDoNotRecordEdits() {
        draft.pick(second.key, area, true)
        assertEquals(R.string.studio_duplicate, draft.error)
        assertEquals(second, draft.pin)
        draft.pick("l:third", StudioArea(56, 56, 1f), false)
        assertEquals(R.string.studio_full, draft.error)
        assertFalse(draft.history.canUndo)
        draft.pick("l:third", area, true)
        assertTrue(draft.pin!!.mono)
        assertNull(draft.error)
        assertEquals(base.current, draft.history.undo().current)
    }

    @Test fun onlyOwnerCanFinishDragAndCancellationLeavesLayoutIntact() {
        assertTrue(draft.startDrag(first))
        assertFalse(draft.startDrag(second))
        draft.finishDrag(second.key)
        assertEquals(first, draft.drag)
        draft.finishDrag(first.key)
        assertNull(draft.drag)
        assertEquals(base.current, draft.layout)
        assertFalse(draft.history.canUndo)
    }

    @Test fun toolbarLeavesTheBottomDockAccessibleAndFollowsTheDrop() {
        val bottom = StudioDraft(base, second.key)
        assertTrue(bottom.top)
        assertTrue(bottom.startDrag(second))
        bottom.drag = second.copy(y = .1f)
        bottom.finishDrag(second.key, area, base.current.pins)
        assertFalse(bottom.top)
        assertTrue(draft.startDrag(first))
        draft.drag = first.copy(y = .95f)
        draft.finishDrag(first.key, area, base.current.pins)
        assertTrue(draft.top)
    }

    @Test fun validDropIsOneEditAndCollisionIsIgnored() {
        val moved = first.copy(x = .2f, y = .2f)
        assertTrue(draft.startDrag(first))
        draft.drag = moved
        draft.finishDrag(first.key, area, base.current.pins)
        assertEquals(moved, draft.pin)
        assertTrue(draft.startDrag(moved))
        draft.drag = moved.copy(x = second.x, y = second.y)
        draft.finishDrag(first.key, area, draft.layout.pins)
        assertEquals(moved, draft.pin)
        assertEquals(base.current, draft.history.undo().current)
        assertNull(draft.drag)
    }

    @Test fun groupPreviewCanBeCancelledWithoutMovingAnything() {
        draft.beginAlignment()
        assertEquals(setOf(first.key), draft.alignment?.keys)
        assertFalse(draft.startDrag(second))
        draft.alignment = draft.alignment!!.toggle(second.key).copy(axis = StudioAxis.Column)
        assertNotNull(draft.alignment?.preview(draft.layout, area))
        draft.alignment = null
        assertEquals(base.current, draft.layout)
        assertFalse(draft.history.canUndo)
        assertTrue(draft.startDrag(second))
    }

    @Test fun applyingThePreviewIsOneUndoStepAndRespectsChangesInSize() {
        draft.beginAlignment()
        draft.alignment = draft.alignment!!.toggle(second.key).copy(axis = StudioAxis.Row)
        val preview = draft.alignment!!.preview(draft.layout, area)!!
        draft.applyAlignment(StudioArea(56, 112, 1f))
        assertEquals(base.current, draft.layout)
        assertNotNull(draft.alignment)
        draft.applyAlignment(area)
        assertNull(draft.alignment)
        assertEquals(preview, draft.layout)
        val undone = draft.history.undo()
        assertEquals(base.current, undone.current)
        assertFalse(undone.canUndo)
        assertEquals(preview, undone.redo().current)
    }
}
