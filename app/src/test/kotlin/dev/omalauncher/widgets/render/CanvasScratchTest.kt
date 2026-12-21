package dev.omalauncher.widgets.render

import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import org.junit.Assert.*
import org.junit.Test

class CanvasScratchTest {
    private val point = Lst(listOf(Num(1.0), Num(2.0)))
    private val other = Obj(mapOf("x" to Num(3.0), "y" to Num(4.0)))

    @Test fun changingLengthsReuseTheBufferWithoutCarryingOverOldCoordinates() {
        val scratch = CanvasScratch()
        assertTrue(scratch.coordinates.isEmpty())
        val long = Lst(List(Builtins.MAX_LIST + 10) { point })
        assertEquals(2 * Builtins.MAX_LIST, scratch.coords(long))
        val buffer = scratch.coordinates
        assertTrue(buffer.size <= 2048)
        val path = KeptPath(Any())
        assertTrue(path.take(long, false, buffer, 2 * Builtins.MAX_LIST))
        val short = Lst(listOf(Null, other, Lst(listOf(Num(7.0))), Obj(mapOf("x" to Num(8.0))), point))
        val count = scratch.coords(short)
        assertSame(buffer, scratch.coordinates)
        assertEquals(4, count)
        assertEquals(1f, path.coords[0])
        assertTrue(path.take(short, false, buffer, count))
        assertArrayEquals(floatArrayOf(3f, 4f, 1f, 2f), path.coords.copyOf(path.size), 0f)
        assertEquals(0, scratch.coords(Null))
        assertTrue(path.take(Null, false, buffer, 0))
        assertEquals(0, path.size)
        assertEquals(2 * Builtins.MAX_LIST, scratch.coords(long))
        assertSame(buffer, scratch.coordinates)
        assertEquals(1f, buffer[0])
    }

    @Test fun unusuallyDeepCallsCanFinishWithoutRetainingAllTheArgumentBuffers() {
        val scratch = CanvasScratch()
        val previous = List(64) { depth -> scratch.arguments(depth) }
        scratch.endFrame()
        val next = List(64) { depth -> scratch.arguments(depth) }
        assertSame(previous.first(), next.first())
        assertNotSame(previous.last(), next.last())
    }

    @Test fun nestedCallsAndSeparateCanvasesHaveIndependentStorage() {
        val first = CanvasScratch()
        val second = CanvasScratch()
        val outer = first.arguments(0)
        outer[0] = 38f
        val inner = first.arguments(1)
        inner[0] = 9f
        second.arguments(0)[0] = 0f
        assertEquals(38f, outer[0])
        assertEquals(9f, inner[0])
        assertSame(outer, first.arguments(0))
        assertSame(inner, first.arguments(1))
        first.coords(Lst(listOf(point)))
        second.coords(Lst(listOf(other)))
        assertNotSame(first.coordinates, second.coordinates)
        assertEquals(1f, first.coordinates[0])
    }
}
