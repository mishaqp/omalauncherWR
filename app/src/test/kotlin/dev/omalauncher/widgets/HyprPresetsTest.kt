package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyprPresetsTest {
    private val bar = HyprBar(
        height = 32, margin = 24, spacing = 12, opacity = 80, bottom = true, floating = false,
        workspaces = WorkspaceMode.Dots, order = BarModule.entries.reversed(), hidden = setOf(BarModule.Add, BarModule.Windows),
    )
    private val style = HyprStyle(
        border = 6, radius = 13, gap = 0, opacity = 46, outerGap = 24, padding = 16, inactiveBorder = 0, inactiveOpacity = 0,
        decorated = false, title = TitleMode.Icon, zoomButton = false, closeButton = false, bar = bar,
        motion = HyprMotion(MotionProfile.Spring, effects = setOf(MotionEffect.Drag)),
    )
    private val source = HyprLayout("source", style = style, primary = .6f, secondary = .25f, mode = TileMode.Dwindle)
        .swap(HyprWindow.Terminal, HyprWindow.Files).hide(HyprWindow.Terminal).toggle(HyprWindow.Music)

    @Test fun previousPagesInheritTheirOwnFrameGapsAndOpacity() {
        val existing = """
            p1 = { id = "first", style = { border = 3, gap = 11, opacity = 55, motion = { profile = "Fast" } } }
            p3 = { id = "second", style = { border = 0, gap = 16, opacity = 99 } }
        """.trimIndent()
        val pages = HyprLayout.restore(existing)
        val first = pages.getValue(1)
        assertEquals(TileMode.Master, first.mode)
        assertEquals(3, first.style.inactiveBorder)
        assertEquals(11, first.style.outerGap)
        assertEquals(55, first.style.inactiveOpacity)
        assertEquals(55, first.style.bar.opacity)
        assertEquals(MotionProfile.Fast, first.style.motion.profile)
        assertEquals(setOf(BarModule.Workspaces), first.style.bar.hidden)
        assertEquals(HyprStyle(border = 0, gap = 16, opacity = 99), pages.getValue(3).style)
        assertEquals(pages, HyprLayout.restore(HyprLayout.cache(pages)))
    }

    @Test fun newFieldsRoundTripAcrossPagesAndTheGridCache() {
        val pages = TileMode.entries.mapIndexed { i, mode ->
            val custom = style.copy(
                title = TitleMode.entries[i], decorated = i > 0,
                bar = bar.copy(workspaces = WorkspaceMode.entries[i], hidden = BarModule.entries.take(i * 3).toSet()),
            )
            source.copy(id = "page$i", mode = mode, style = custom)
        }
        val cache = pages.withIndex().associate { it.index + 1 to it.value }
        assertEquals(cache, HyprLayout.restore(HyprLayout.cache(cache)))
        val home = HomeLayout(6, pages.map { TilePage(emptyList(), it) })
        val restored = HomeFile.decode(Toml.parse(Toml.write(HomeFile.encode(emptyMap(), home))), 6)
        assertTrue(restored.problems.toString(), restored.problems.isEmpty())
        assertEquals(home, restored.layout)
    }

    @Test fun namesAreValuesAndCanBeSharedBetweenCollections() {
        val name = "Работа.12 # [a] \"x\" \\ 💡"
        val presets = HyprPresets(
            styles = linkedMapOf(name to style, "仕事" to HyprStyle()),
            layouts = linkedMapOf(name to HyprArrangement.from(source)),
        )
        val raw = presets.encode()
        assertFalse(raw.contains("source"))
        val result = HyprPresets.decode(raw)
        assertEquals(presets, result)
        assertEquals(presets.styles.keys.toList(), result.styles.keys.toList())
        val target = HyprLayout("another", enabled = false)
        val applied = result.layouts.getValue(name).apply(target)
        assertEquals(source.copy(id = "another", enabled = false, style = target.style), applied)
        assertEquals(HyprPresets(), HyprPresets.decode(HyprPresets().encode()))
    }

    @Test fun themesChangeOnlyTheirPalette() {
        assertEquals(5, HyprTheme.entries.map { it.apply(style) }.distinct().size)
        for (theme in HyprTheme.entries) {
            val result = theme.apply(style)
            assertEquals(style, result.copy(accent = style.accent, background = style.background, inactive = style.inactive))
        }
        assertEquals(0xff000000.toInt(), HyprTheme.Oled.apply(style).background)
    }

    @Test fun corruptOrFutureEntriesCannotBreakValidSettings() {
        assertEquals(HyprPresets(), HyprPresets.decode("styles = ["))
        val presets = HyprPresets.decode(
            """
            styles = [false, { name = "", value = {} }, { name = "test", value = { border = 4, title = "?", outer-gap = 999 } }]
            layouts = [{name = "tall", value = {mode = "?", secondary = 3, hidden = ["Files"], zoom = "Files"}}]
            """.trimIndent(),
        )
        assertEquals(mapOf("test" to HyprStyle(border = 4)), presets.styles)
        val layout = presets.layouts.getValue("tall")
        assertEquals(TileMode.Master, layout.mode)
        assertEquals(.51f, layout.secondary)
        assertNull(layout.zoom)
        val invalid = mapOf(
            "height" to -1, "spacing" to Double.NaN, "margin" to 3.9, "opacity" to 110, "bottom" to true,
            "workspaces" to "?", "order" to listOf("Settings", "not-known", "Settings"), "hidden" to listOf(4),
        )
        val result = HyprStyle.decode(mapOf("opacity" to 44, "bar" to invalid)).bar
        assertEquals(HyprBar(opacity = 44, bottom = true, order = listOf(BarModule.Settings) + BarModule.entries.dropLast(1)), result)
    }
}
