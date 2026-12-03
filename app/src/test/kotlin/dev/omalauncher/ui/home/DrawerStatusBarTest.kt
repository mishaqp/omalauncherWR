package dev.omalauncher.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerStatusBarTest {
    @Test fun topAndBottomUseTheirOwnPixelsEvenWhenCardsFillTheMiddleOfTheBottomRow() {
        val top = Color(0xff333366)
        val bottom = Color(0xff1a1921)
        val pixels = IntArray(62) { i -> when {
            i < 31 -> top.toArgb()
            i < 34 || i >= 59 -> bottom.toArgb()
            else -> Color.White.toArgb()
        } }
        assertEquals(DrawerEdges(top, bottom), drawerEdges(pixels, Color.DarkGray))
    }

    @Test fun clearCornersOfARoundedSurfaceDoNotEraseItsBottomColor() {
        val bottom = Color(0xff1a1921)
        val pixels = IntArray(62) { i -> if (i in 34..58) bottom.toArgb() else 0 }
        assertEquals(bottom, drawerEdges(pixels, Color.DarkGray).bottom)
        assertEquals(Color.Transparent, drawerEdges(IntArray(62), Color.DarkGray).bottom)
    }

    @Test fun blackDrawerOverridesGrayThemeWithoutPickingOutHeaderDetails() {
        val samples = IntArray(31) { if (it % 5 == 0) Color.White.toArgb() else Color.Black.toArgb() }
        val theme = Color(0xff272727)
        val edge = drawerEdgeColor(samples, theme)
        assertEquals(Color.Black, edge)
        assertFalse(darkDrawerStatusIcons(edge, theme, 1f, false))
    }

    @Test fun transparentAndTranslucentEdgesKeepTheirAlpha() {
        assertEquals(Color.Transparent, drawerEdgeColor(intArrayOf(0, 0, -1), Color.White))
        val translucent = Color(0x80000000)
        assertEquals(translucent, drawerEdgeColor(intArrayOf(translucent.toArgb()), Color.White))
        assertTrue(darkDrawerStatusIcons(Color.Transparent, Color.Black, 1f, true))
    }

    @Test fun iconContrastFollowsDrawerAsItFadesInAndOut() {
        assertFalse(darkDrawerStatusIcons(Color.White, Color.Black, 0f, false))
        assertFalse(darkDrawerStatusIcons(Color.White, Color.Black, 0.1f, false))
        assertTrue(darkDrawerStatusIcons(Color.White, Color.Black, 1f, false))
        assertTrue(darkDrawerStatusIcons(Color.Black, Color.White, 0.1f, true))
        assertFalse(darkDrawerStatusIcons(Color.Black, Color.White, 1f, true))
    }
}
