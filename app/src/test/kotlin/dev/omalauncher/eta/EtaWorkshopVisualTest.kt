package dev.omalauncher.eta

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.omalauncher.ui.files.lineStarts
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.WNode
import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopVisualTest {
    private val first = EtaWorkshopTextSite(4, 3)
    private val second = EtaWorkshopTextSite(5, 6)
    private val line = Rect(0f, 0f, 70f, 20f)

    @Test fun locationsMatchTheActualCompilerIncludingUnicodeAndInlineNodes() {
        val source = """
            widget "🍏" {
                meta { owl: 21 }
                Row { Text { text: "é" } Button { text: "tap" } }
            }
        """.trimIndent()
        val children = (Compiler.compile(source).root.single() as WNode.Element).children
        val starts = lineStarts(source)
        assertEquals(EtaWorkshopTextSite(3, 11), EtaWorkshopTextSite.at(starts, children[0].pos))
        assertEquals(EtaWorkshopTextSite(3, source.lines()[2].indexOf("Button") + 1), EtaWorkshopTextSite.at(starts, children[1].pos))
    }

    @Test fun aScrolledEdgeIsNormalButAnOverflowingTextBoxStillTruncates() {
        fun label(scroll: Boolean, overflow: EtaWorkshopTextIssue? = null, clip: Rect = Rect(0f, 0f, 80f, 40f)) =
            etaWorkshopVisibleLabel(first, listOf(line), overflow, clip, Offset(40f, 10f), 1f, 2f, scroll)
        assertEquals(EtaWorkshopTextIssue.Clipped, label(false)?.overflow)
        assertEquals(listOf(Rect(20f, 5f, 40f, 15f)), label(false)?.lines)
        assertNull(label(true)?.overflow)
        assertEquals(EtaWorkshopTextIssue.Ellipsis, label(true, EtaWorkshopTextIssue.Ellipsis)?.overflow)
        assertNull(label(true, EtaWorkshopTextIssue.Ellipsis, Rect.Zero))
    }

    @Test fun lineBoxesExcludePaddingWhitespaceBetweenLinesAndMinorRounding() {
        val firstLabel = EtaWorkshopVisualLabel(first, listOf(line, line.translate(Offset(0f, 40f))))
        val secondLabel = EtaWorkshopVisualLabel(second, listOf(line.translate(Offset(0f, 19.8f)), line.translate(Offset(70f, 40f))))
        val report = EtaWorkshopVisualReport(null, 220, 100, listOf(firstLabel, secondLabel))
        assertTrue(report.warnings.isEmpty())
        assertNull(report.diagnostic())
    }

    @Test fun overlappingInstancesFromOneLoopAreDistinctAndRepeatedWarningsAreBounded() {
        val sameSite = EtaWorkshopVisualLabel(first, listOf(line))
        val repeats = EtaWorkshopVisualReport(null, 90, 50, List(80) { sameSite })
        assertEquals(listOf(EtaWorkshopVisualWarning(EtaWorkshopTextIssue.Overlap, first, first)), repeats.warnings)
        val many = EtaWorkshopVisualReport(2 to 1, 90, 50, List(80) {
            EtaWorkshopVisualLabel(EtaWorkshopTextSite(it + 1, 2), listOf(line), EtaWorkshopTextIssue.Clipped)
        })
        assertEquals(24, many.warnings.size)
        assertTrue(many.diagnostic()!!.length < 2000)
    }

    @Test fun tapSelectionUsesNormalizedCoordinatesAndRejectsDistantOrInvalidPoints() {
        val a = EtaWorkshopVisualLabel(first, listOf(line))
        val b = EtaWorkshopVisualLabel(second, listOf(line.translate(Offset(100f, 20f))))
        val report = EtaWorkshopVisualReport(null, 200, 150, listOf(a, b))
        assertEquals(4, report.nearestLine(.1f, .1f))
        assertEquals(5, report.nearestLine(.49f, .2f))
        assertNull(report.nearestLine(.5f, .9f))
        assertNull(report.nearestLine(-.01f, 0f))
        assertNull(report.nearestLine(Float.NaN, 0f))
    }

    @Test fun eachSizeGetsItsOwnWarningsAndRemovedLabelsDoNotSurviveTheNextReport() {
        val small = EtaWorkshopVisualReport(2 to 1, 90, 50, listOf(
            EtaWorkshopVisualLabel(first, emptyList(), EtaWorkshopTextIssue.Clipped),
            EtaWorkshopVisualLabel(second, listOf(line), EtaWorkshopTextIssue.Ellipsis),
        ))
        val large = EtaWorkshopVisualReport(4 to 2, 180, 100, listOf(EtaWorkshopVisualLabel(second, listOf(line))))
        assertTrue(small.diagnostic()!!.contains("2x1 cells, 90x50 dp"))
        assertTrue(small.diagnostic()!!.contains("4:3 text clipped"))
        assertEquals(2, small.warnings.size)
        assertNull(large.diagnostic())
        assertEquals(1, large.measured)
    }
}
