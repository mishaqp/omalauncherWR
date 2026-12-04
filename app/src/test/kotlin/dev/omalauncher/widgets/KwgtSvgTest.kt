package dev.omalauncher.widgets

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KwgtSvgTest {
    @Test fun acceptsCommonOriginalIconGeometryAndPresentation() {
        val pathIcon = """<?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
              <g transform="translate(1,2) rotate(15,32,32)" fill="none" stroke="#A2DED7" stroke-width="2" stroke-linecap="round">
                <path d="M12,30h40v2H12ZM2.5e0 0 L6-4z"/>
                <circle cx="32" cy="30" r="10"/>
                <polyline points="8,8 12,20 16,24"/>
              </g>
            </svg>""".trimIndent().toByteArray()
        assertTrue(KwgtSvg.accepts(pathIcon))
        assertTrue(accepts("""<svg xmlns="http://www.w3.org/2000/svg" width="48px" height="48"><rect width="20" height="12"/></svg>"""))
    }

    @Test fun rejectsEmbeddedResourcesStylesAndMarkup() {
        for (invalid in listOf(
            """<image href="picture.png"/>""",
            """<use href="#shape"/>""",
            """<path d="M0 0" onclick="open()"/>""",
            """<style>.shape { fill: blue; }</style>""",
            """<path d="M0 0" fill="url(#gradient)"/>""",
            """<path d="M0 0" style="fill:#123456"/>""",
            """<foreignObject/>""",
            """<script/>""",
            """<path xmlns="urn:not-svg" d="M0 0"/>""",
            """<![CDATA[test]]>""",
            """<?processing ignored?>""",
        )) assertFalse(invalid, accepts(icon(invalid)))
        assertFalse(accepts("<!DOCTYPE svg>${icon("")}"))
        assertFalse(accepts("""<?xml version="1.0" encoding="UTF-16"?>${icon("")}"""))
    }

    @Test fun rejectsMalformedEncodingInvalidCanvasesAndOverlargeDocuments() {
        assertFalse(KwgtSvg.accepts(byteArrayOf(0xC0.toByte(), 0xAF.toByte())))
        assertFalse(accepts("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 0 48"/>"""))
        assertFalse(accepts("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 99999"/>"""))
        assertFalse(accepts(icon("<circle>")))
        assertFalse(accepts(icon("<g>".repeat(16) + "</g>".repeat(16))))
        assertFalse(accepts(icon("<circle/>".repeat(1024))))
        assertFalse(accepts(icon(" ".repeat(KwgtSvg.LIMIT))))
    }

    private fun accepts(xml: String) = KwgtSvg.accepts(xml.toByteArray())
    private fun icon(content: String) = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">$content</svg>"""
}
