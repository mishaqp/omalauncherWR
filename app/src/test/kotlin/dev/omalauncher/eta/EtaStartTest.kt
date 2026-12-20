package dev.omalauncher.eta

import dev.omalauncher.theme.ThemePalette
import org.junit.Assert.*
import org.junit.Test

class EtaStartTest {
    @Test fun actionsReflectFocusedContentAndAvailableContext() {
        assertEquals(listOf(EtaStartAction.Review), etaStartActions(widget = true, project = true, linux = true, workspace = false))
        assertEquals(listOf(EtaStartAction.Development, EtaStartAction.Widget, EtaStartAction.Browser, EtaStartAction.Workspace),
            etaStartActions(widget = false, project = false, linux = false, workspace = true))
        assertEquals(EtaStartAction.entries.toSet() - EtaStartAction.Review - EtaStartAction.Browser,
            etaStartActions(widget = false, project = true, linux = true, workspace = true).toSet())
    }

    @Test fun personalOrderSurvivesUnavailableActionsDuplicatesAndUnknownVersions() {
        val layout = EtaStartLayout.read("Workspace,-Widget,Terminal,Old,Terminal")
        val available = etaStartActions(false, false, false, true)
        assertEquals(listOf(EtaStartAction.Workspace, EtaStartAction.Development, EtaStartAction.Browser), layout.show(available))
        assertEquals(layout, EtaStartLayout.read(layout.write()))
        assertEquals(EtaStartAction.entries.size, layout.order.distinct().size)
        val swapped = layout.move(EtaStartAction.Terminal, -1)
        assertEquals(EtaStartAction.Terminal, swapped.order[1])
        assertEquals(swapped, swapped.move(EtaStartAction.Workspace, -1))
        assertEquals(listOf(EtaStartAction.Review), swapped.show(listOf(EtaStartAction.Review)))
        assertTrue(EtaStartAction.Widget in swapped.toggle(EtaStartAction.Widget).show(available))
    }

    @Test fun recentLinkNeverSelectsAnotherAccountDeletedChatOrWidget() {
        val base = EtaTaskRecord("open", null, "one", "turn", 1)
        val records = listOf(base, base.copy(sessionId = "other", owner = "two"), base.copy(sessionId = "widget", target = "face.owl"),
            base.copy(sessionId = "deleted"), base.copy(sessionId = "recent"))
        assertEquals("recent", etaStartRecent(records, "one", "open", setOf("open", "other", "widget", "recent"))?.sessionId)
        assertNull(etaStartRecent(records, "one", "open", setOf("open", "other", "widget")))
    }

    @Test fun composerStaysSeparateOnBlackAndGraphite() {
        val pureBlack = ThemePalette(mapOf("background" to "#000000", "surface" to "#000000", "foreground" to "#FFFFFF"))
        for (choice in listOf(EtaChatTheme.Amoled, EtaChatTheme.Graphite, EtaChatTheme.Launcher)) {
            val tones = etaThemePalette(EtaChatAppearance(choice), true, pureBlack)
            assertTrue(etaContrast(tones.input, tones.background) > 1.15)
            assertTrue(etaContrast(tones.input, tones.text) >= 7)
        }
    }
}
