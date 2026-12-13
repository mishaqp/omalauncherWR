package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CurlMeshTest {
    @Test
    fun firstStepUsesTheDisplayRateThenTracksRealFrames() {
        for (rate in listOf(60f, 90f, 120f)) {
            val clock = CurlFrameTime(rate)
            assertEquals(1f / rate, clock.step(0L), 1e-7f)
            assertEquals(.011f, clock.step(11_000_000L), 1e-7f)
            assertEquals(.008f, clock.step(19_000_000L), 1e-7f)
            assertEquals(.034f, clock.step(1_000_000_000L), 1e-7f)
        }
    }

    @Test
    fun missingOrInvalidDisplayFallsBackToSixtyHertz() {
        for (rate in listOf(null, 0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(1f / 60, CurlFrameTime(rate).step(1L), 1e-7f)
        }
    }

    @Test
    fun textureCoordinatesChangeOnlyWhenDimensionsChange() {
        val mesh = CurlMesh()
        for ((wide, high) in listOf(1220f to 2712f, 2712f to 1220f, 1356f to 1220f, 1356f to 1120f)) {
            assertTrue(mesh.resize(wide, high))
            repeat(120) { assertFalse(mesh.resize(wide, high)) }
            var i = 0
            for (row in 0..MESH_ROWS) for (column in 0..MESH_COLUMNS) {
                assertEquals(column.toFloat() / MESH_COLUMNS * wide, mesh.onPicture[i++], 0f)
                assertEquals(row.toFloat() / MESH_ROWS * high, mesh.onPicture[i++], 0f)
            }
        }
    }

    @Test
    fun changingFoldsKeepTheOriginalWindingAndOneColumnOfBackOverlap() {
        val mesh = CurlMesh()
        val random = Random(37)
        val fold = IntArray(MESH_ROWS + 1)
        repeat(75) { frame ->
            when (frame % 5) {
                0 -> fold.fill(MESH_COLUMNS)
                1 -> fold.fill(0)
                2 -> fold.fill(MESH_COLUMNS / 2)
                3 -> fold[random.nextInt(fold.size)] = random.nextInt(MESH_COLUMNS + 1)
                else -> fold.indices.forEach { fold[it] = random.nextInt(MESH_COLUMNS + 1) }
            }
            for (back in listOf(false, false, true, true, false)) {
                val count = mesh.indexCount(fold, back)
                var i = 0
                for (row in 0 until MESH_ROWS) {
                    val start = if (back) maxOf(0, minOf(fold[row], fold[row + 1]) - 1) else 0
                    val end = if (back) MESH_COLUMNS else maxOf(fold[row], fold[row + 1])
                    for (column in start until end) {
                        val left = row * (MESH_COLUMNS + 1) + column
                        val below = left + MESH_COLUMNS + 1
                        assertEquals(left, mesh.triangles[i++].toInt())
                        assertEquals(below, mesh.triangles[i++].toInt())
                        assertEquals(left + 1, mesh.triangles[i++].toInt())
                        assertEquals(left + 1, mesh.triangles[i++].toInt())
                        assertEquals(below, mesh.triangles[i++].toInt())
                        assertEquals(below + 1, mesh.triangles[i++].toInt())
                    }
                }
                assertEquals(i, count)
            }
        }
    }
}
