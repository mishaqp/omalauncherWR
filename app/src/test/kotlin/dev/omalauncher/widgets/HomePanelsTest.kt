package dev.omalauncher.widgets

import org.junit.Assert.*
import org.junit.Test

class HomePanelsTest {
    private fun pick(page: Int, vararg files: String, face: Boolean = false) =
        homePanels(page, face) { name -> name.takeIf { it in files } }

    @Test fun noOverridesRetainTheOriginalAndFacesNeverUseGridBars() {
        assertEquals(HomePanels<String>(), pick(1))
        for (page in -2..0) assertEquals(HomePanels<String>(), pick(page, "oml-combined.owl"))
        assertEquals(HomePanels<String>(), pick(4, "oml-now-p4.owl", "oml-dock.owl", face = true))
    }

    @Test fun sharedInsetsIgnorePerPagePanels() {
        val files = setOf("oml-dock.owl", "oml-now.owl", "oml-combined-p3.owl")
        assertEquals(HomePanels("oml-now.owl", "oml-dock.owl"), globalHomePanels { it.takeIf(files::contains) })
    }

    @Test fun overridesDoNotLeakAcrossPages() {
        val files = arrayOf("oml-dock.owl", "oml-now.owl", "oml-dock-p2.owl", "oml-preview-now-abc.owl")
        assertEquals(HomePanels("oml-now.owl", "oml-dock-p2.owl"), pick(2, *files))
        assertEquals(HomePanels("oml-now.owl", "oml-dock.owl"), pick(3, *files))
    }

    @Test fun aSharedBarUsesTheFirstVisiblePageWithAnOverride() {
        val files = setOf("oml-now-p1.owl", "oml-combined-p2.owl", "oml-dock.owl")
        fun pickPair(first: Int, next: Int?) = homePanels(first, false, next) { it.takeIf(files::contains) }
        assertEquals(HomePanels("oml-now-p1.owl", "oml-dock.owl"), pickPair(1, 2))
        assertEquals(HomePanels(null, "oml-combined-p2.owl", true), pickPair(3, 2))
        assertEquals(HomePanels(null, "oml-dock.owl"), pickPair(3, null))
    }

    @Test fun matchingCombinedPanelOwnsBothSlotsAndLocalAlwaysBeatsGlobal() {
        val both = arrayOf("oml-combined.owl", "oml-now.owl", "oml-dock-p2.owl", "oml-combined-p3.owl", "oml-now-p3.owl")
        assertEquals(HomePanels(null, "oml-combined.owl", true), pick(1, *both))
        assertEquals(HomePanels("oml-now.owl", "oml-dock-p2.owl"), pick(2, *both))
        assertEquals(HomePanels(null, "oml-combined-p3.owl", true), pick(3, *both))
        assertEquals(HomePanels("oml-now-p4.owl", null), pick(4, "oml-now-p4.owl", "oml-combined.owl"))
    }

    @Test fun onlyExactSlotNamesAndStagedFilesAreReserved() {
        for (file in listOf("strip.owl", ".stock-strip.owl", "oml-dock-p0.owl", "oml-now-p01.owl", "oml-dock-p2147483648.owl",
            "personal-oml-dock.owl", "oml-other.owl", "oml-now.owl.bak", "oml-preview-dock-../../x.owl")) {
            assertNull(file, homePanelKind(file))
        }
        assertEquals(PanelKind.DOCK, homePanelKind("oml-dock-p2147483647.owl"))
        for (name in listOf("oml-preview-dock-backup.owl", "oml-preview-now-abcdefghij.owl", "oml-preview-dock-omltmp-title.owl")) {
            assertFalse(isPanelPreview(name))
            assertNull(homePanelKind(name))
        }
        assertEquals(PanelKind.NOW, homePanelKind("oml-preview-now-omltmp-123abC7890.owl"))
        assertEquals(PanelKind.COMBINED, homePanelKind("oml-combined.owl"))
    }

    @Test fun templatesAndStagingAloneNeverTakeOverTheHomeScreen() {
        assertEquals(HomePanels<String>(), pick(1, "examples/oml-dock.owl", "oml-preview-dock-abc.owl", "strip.owl"))
    }
}
