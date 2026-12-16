package dev.omalauncher.androidwindow

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TileMotionTest {
    @Test fun viewCoordinatesUseEachActualRasterDimension() {
        assertEquals(271f, 542f * checkNotNull(tileScale(1084, 542)), .001f)
        assertEquals(411.5f, 549.5f * checkNotNull(tileScale(1099, 823)), .001f)
        assertEquals(32f, 10f * checkNotNull(tileScale(10, 32)), .001f)
        assertNull(tileScale(0, 100))
        assertNull(tileScale(10, -1))
    }

    @Test fun pointersKeepTheirIdsWhenTheFirstFingerLifts() {
        val a = 1 shl 31
        val b = 1 shl 4
        val both = a or b
        assertEquals(a, touchTransition(0, a, MotionEvent.ACTION_DOWN, a))
        assertEquals(both, touchTransition(a, both, MotionEvent.ACTION_POINTER_DOWN, b))
        assertEquals(both, touchTransition(both, both, MotionEvent.ACTION_MOVE, a))
        assertEquals(b, touchTransition(both, both, MotionEvent.ACTION_POINTER_UP, a))
        assertEquals(b, touchTransition(b, b, MotionEvent.ACTION_MOVE, b))
        assertEquals(0, touchTransition(b, b, MotionEvent.ACTION_UP, b))
    }

    @Test fun incompleteOrCancelledGesturesCannotResumeOnANewSurface() {
        assertNull(touchTransition(0, 3, MotionEvent.ACTION_DOWN, 1))
        assertNull(touchTransition(0, 1, MotionEvent.ACTION_MOVE, 1))
        assertNull(touchTransition(0, 1, MotionEvent.ACTION_UP, 1))
        assertNull(touchTransition(1, 3, MotionEvent.ACTION_POINTER_DOWN, 1))
        assertNull(touchTransition(1, 3, MotionEvent.ACTION_POINTER_UP, 2))
        assertNull(touchTransition(3, 3, MotionEvent.ACTION_UP, 2))
        assertNull(touchTransition(3, 3, MotionEvent.ACTION_MOVE, 4))
        assertNull(touchTransition(1, 1, MotionEvent.ACTION_POINTER_UP, 1))
    }
}
