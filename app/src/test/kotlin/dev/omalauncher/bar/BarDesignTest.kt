package dev.omalauncher.bar

import org.junit.Assert.*
import org.junit.Test

class BarDesignTest {
    private val classic = """{"background":"#13151A","color":"#FFFFFF","muted":"#B0B7C8","accent":"#B5D0FF","border":"#35405A","borderWidth":1,"radius":22,"fontSize":16,"font":"sans"}"""
    private val id = "a0".repeat(32)
    private val app = "app:com.example/.MainActivity@1234"

    private fun withFields(extra: String) = classic.dropLast(1) + "," + extra + "}"

    @Test fun acceptedWr78StyleAtTheContrastBoundaryIsNotLost() {
        val style = classic.replace("#13151A", "#000000").replace("#FFFFFF", "#458301")
        assertEquals(style, BarDesign.parse(style)?.encode())
    }

    @Test fun classicFormKeepsExactTextAndLengthLimit() {
        assertEquals(classic, BarDesign().encode())
        assertEquals(BarDesign(), BarDesign.parse(classic.padEnd(1024)))
        assertNull(BarDesign.parse(classic.padEnd(1025)))
        assertEquals(classic, BarDesign.parse(withFields(""""left":[],"right":[],"height":48,"mic":true"""))?.encode())
    }

    @Test fun editableDraftCanIncludeEverySettingWithoutChangingCanonicalStorage() {
        val expanded = BarDesign().encode(includeDefaults = true)
        assertEquals(
            withFields(""""height":48,"opacity":100,"blur":0,"image":"","agent":true,"mic":true,"eta":true,"animation":"none","left":[],"right":[]"""),
            expanded,
        )
        assertEquals(classic, BarDesign.parse(expanded)?.encode())
    }

    @Test fun nestedButtonsAndGraphicsRoundTripWithStableOrderAndDistinctReferences() {
        val style = BarDesign(
            height = 88, opacity = 0, blur = 24, image = id, animation = "scale",
            agent = false, mic = false, eta = false,
            left = listOf(BarButton("image:$id", app, "drawer", 16), BarButton("star", "none", "terminal")),
            right = listOf(BarButton(app, "eta", "app:org.example", 40), BarButton("camera", "search", "voice")),
        )
        val encoded = style.encode()
        assertEquals(style, BarDesign.parse(encoded))
        assertEquals(style, BarDesign.parse(encoded.replace("/", "\\/").replace(",", ",\n ")))
        assertEquals(encoded, BarDesign.parse(encoded.padEnd(4096))?.encode())
        assertNull(BarDesign.parse(encoded.padEnd(4097)))
        assertEquals(setOf("image:$id", app, "app:org.example"), style.refs())
        val buttons = withFields(""""left":[{"tap":"settings","icon":"heart"}],"animation":"fade"""")
        assertEquals(BarDesign(left = listOf(BarButton("heart", "settings")), animation = "fade"), BarDesign.parse(buttons))
    }

    @Test fun rejectsDuplicateAndUnexpectedFieldsMalformedJsonAndWrongScalarTypes() {
        for (fields in listOf(
            """"height":48,"height":49""", """"opacity":"80"""", """"animation":null""", """"mic":"false"""",
            """"height":048""", """"height":48.0""", """"height":48e0""", """"height":999999999999999""",
            """"agent":false,"mic":true,"run":"ls"""", """"left":null""", """"left":{}""", """"right":[[]]""",
            """"left":[{"icon":"star","tap":"none","tap":"eta"}]""", """"left":[{"icon":"star"}]""",
            """"left":[{"tap":"eta"}]""", """"left":[{"tap":"eta","icon":"heart","extra":0}]""",
            """"left":[{"tap":"eta","icon":"heart"},]""", """"left":[{"tap":"eta","icon":"heart","size":"24"}]""",
            """"left":[{"tap":"eta","icon":"heart","hold":null}]""", """"right":""" + "[".repeat(2000),
        )) assertNull(fields, BarDesign.parse(withFields(fields)))
        val valid = withFields(""""left":[{"icon":"star","tap":"eta"}]""")
        for (length in valid.indices) assertNull(BarDesign.parse(valid.take(length)))
    }

    @Test fun limitsApplyToBothSidesAndToManualDrafts() {
        val group = List(3) { BarButton("star", "eta") }
        val full = BarDesign(left = group, right = group)
        assertEquals(full, BarDesign.parse(full.encode()))
        for (draft in listOf(
            full.copy(left = group + group), full.copy(height = 47), full.copy(height = 89),
            full.copy(opacity = -1), full.copy(opacity = 101), full.copy(blur = -1), full.copy(blur = 25),
            full.copy(animation = "spin"), full.copy(color = full.background), full.copy(font = "file:///font"),
            full.copy(left = listOf(BarButton("star", "search", size = 15))),
            full.copy(right = listOf(BarButton("star", "search", size = 41))),
        )) assertEquals("", draft.encode())
    }

    @Test fun onlyLocalImagesAndAllowlistedActionsCanBeBound() {
        for (bad in listOf(
            "", "run:echo", "https://example.org", "content://picker/1", "file:///img", "/tmp/file", "../img",
            "app:com.example/../file", "app:com.example@2", "app:com.example/.Home@-1", "app:com.example/.Home@9223372036854775808",
            "app:com.example/.Home;id", "app:com.example//.Home", "app:com..example", "app:com.example/.Home@",
            "image:" + id.drop(1), "image:" + id.uppercase(), "image:../$id",
        )) {
            assertNull(bad, BarDesign.parse(withFields(""""left":[{"icon":"$bad","tap":"eta"}]""")))
            assertNull(bad, BarDesign.parse(withFields(""""left":[{"icon":"eta","tap":"$bad"}]""")))
            assertNull(bad, BarDesign.parse(withFields(""""right":[{"icon":"eta","tap":"none","hold":"$bad"}]""")))
            if (bad.isNotEmpty()) assertNull(bad, BarDesign.parse(withFields(""""image":"$bad"""")))
        }
        assertNull(BarDesign.parse(withFields(""""left":[{"icon":"star","tap":"image:$id"}]""")))
        assertNull(BarDesign.parse(withFields(""""left":[{"icon":"star","tap":"heart"}]""")))
    }
}
