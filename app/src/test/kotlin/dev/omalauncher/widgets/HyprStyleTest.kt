package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Test

class HyprStyleTest {
    @Test fun independentWindowStylesRoundTripWithThePageTables() {
        val first = HyprStyle(border = 0, radius = 30, gap = 4, opacity = 50, accent = 0xff9edb7a.toInt())
        val second = HyprStyle(border = 4, radius = 0, gap = 24, opacity = 100, background = 0xff010203.toInt(), inactive = 0xff65789a.toInt())
        val text = Toml.write(mapOf("page" to listOf(first, second).map { mapOf("style" to it.encode()) }))
        val pages = Toml.parse(text).getValue("page") as List<*>
        assertEquals(listOf(first, second), pages.map { HyprStyle.decode((it as Map<*, *>)["style"]) })
    }

    @Test fun invalidSettingsCannotOversizeWindowsOrDropValidFields() {
        assertEquals(HyprStyle(), HyprStyle.decode(null))
        val data = mapOf(
            "gap" to -8.0, "opacity" to Double.POSITIVE_INFINITY, "border" to 3.7, "radius" to 14.0,
            "inactive" to true, "accent" to "#00aaBB", "background" to "#00000000",
        )
        assertEquals(HyprStyle(radius = 14, accent = 0xff00aabb.toInt()), HyprStyle.decode(data))
    }
}
