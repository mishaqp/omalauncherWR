package dev.omalauncher.widgets

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KwgtLiveProbeTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun theMarkerReadsTheAndroidBroadcastWithoutChangingExistingLayersOrFlows() {
        val source = JSONObject("""{
            "preset_info":{"version":13,"width":200,"height":120},
            "preset_root":{"viewgroup_items":[{"internal_type":"TextModule","text_expression":"Release"}],
            "internal_flows":[{"title":"Real Flow"}]}
        }""")
        val probe = KwgtLiveProbe("p123abc")
        val preset = probe.preset(source)
        val root = preset.getJSONObject("preset_root")
        val items = root.getJSONArray("viewgroup_items")
        assertEquals(2, items.length())
        assertEquals("Release", items.getJSONObject(0).getString("text_expression"))
        assertEquals("Real Flow", root.getJSONArray("internal_flows").getJSONObject(0).getString("title"))
        assertEquals(13, preset.getJSONObject("preset_info").getInt("version"))
        val marker = items.getJSONObject(1)
        assertEquals(10, marker.getJSONObject("internal_toggles").getInt("paint_color"))
        assertTrue(marker.getJSONObject("internal_formulas").getString("paint_color").contains("br(omalauncher,p123abc)"))
        assertEquals(1, source.getJSONObject("preset_root").getJSONArray("viewgroup_items").length())
        assertEquals(
            mapOf(
                "org.kustom.action.EXT_NAME" to "omalauncher",
                "org.kustom.action.VAR_NAME" to "p123abc",
                "org.kustom.action.VAR_VALUE" to "on1",
            ),
            probe.signal(KwgtProbeFrame.ON_FIRST).extras,
        )
    }

    @Test fun blankAndAmbiguousPixelsDoNotProveAState() {
        assertNull(kwgtProbeMarker(IntArray(1024)))
        assertNull(kwgtProbeMarker(IntArray(1024) { if (it == 2) 0xfff113cd.toInt() else 0xff1d1c1b.toInt() }))
        val on = IntArray(1024) { if (it in 470..509) 0xfff113cd.toInt() else 0xff1d1c1b.toInt() }
        assertEquals(KwgtProbeFrame.ON_FIRST, kwgtProbeMarker(on))
        val two = on.copyOf().apply { for (i in 520..559) this[i] = 0xff28f217.toInt() }
        assertNull(kwgtProbeMarker(two))
    }

    @Test fun anOldOnFrameCannotProveTheThirdStep() = runBlocking {
        var available = KwgtProbeFrame.BASELINE
        val sent = mutableListOf<String>()
        val confirmed = KwgtLiveProbe("p123abc").verify(
            send = {
                sent += it.value
                available = if (it == KwgtProbeFrame.ON_LAST) KwgtProbeFrame.ON_FIRST else it
            },
            observe = { available == it },
        )
        assertEquals(listOf("on1", "off2", "on3"), sent)
        assertEquals(listOf(KwgtProbeFrame.BASELINE, KwgtProbeFrame.ON_FIRST, KwgtProbeFrame.OFF), confirmed)
    }

    @Test fun aMissingBaselineDoesNotSendTestSignals() = runBlocking {
        val confirmed = KwgtLiveProbe("p123abc").verify(
            send = { error("must not send a signal without the live test preset") },
            observe = { false },
        )
        assertTrue(confirmed.isEmpty())
    }

    @Test fun anInterruptionPreservesTheOriginalUntilItsReloadIsConfirmed() {
        val (original, test) = archives()
        val revisions = KwgtRevisions(files.root)
        revisions.stageProbe(original, test, "Probe", 8)
        revisions.read(test.name) { it.readText() }
        assertFalse(revisions.reconcile(160, KwgtWidgetState(true, "Probe"), retireUnfetched = false))
        assertTrue(original.exists())
        val restarted = KwgtRevisions(files.root)
        assertTrue(restarted.hasProbe(160))
        assertEquals(listOf(160), restarted.probeIds())
        assertEquals(KwgtProbeRollback.Reload(original), restarted.probeRollback(160, "Original", KwgtWidgetState(true, "Probe"), 8))
        assertTrue(original.exists() && test.exists())
        assertEquals(KwgtProbeRollback.Restored, KwgtRevisions(files.root).probeRollback(160, "Original", KwgtWidgetState(true, "Original"), 8))
        assertEquals("original bytes", original.readText())
        assertFalse(test.exists())
        assertFalse(restarted.hasProbe(160))
        assertTrue(restarted.probeIds().isEmpty())
    }

    @Test fun aFetchedProbeWithUnknownOutcomeDoesNotRaceAnotherLoadOrDiscardTheOriginal() {
        val (original, test) = archives()
        val revisions = KwgtRevisions(files.root)
        revisions.stageProbe(original, test, "Probe", 8)
        revisions.read(test.name) { it.readText() }
        assertEquals(KwgtProbeRollback.Waiting, revisions.probeRollback(160, "Original", KwgtWidgetState(true, "Original"), 8))
        assertEquals(KwgtProbeRollback.Waiting, revisions.probeRollback(160, "Original", KwgtWidgetState(true, "Manual edit"), 8))
        assertTrue(original.exists() && test.exists())
        assertEquals(KwgtProbeRollback.Restored, revisions.probeRollback(160, "Original", KwgtWidgetState(true, "Original"), 9))
        assertFalse(test.exists())
        assertTrue(original.exists())
    }

    @Test fun aProbeKustomNeverFetchedCanBeRetiredWithoutReloadingTheOriginal() {
        val (original, test) = archives()
        val revisions = KwgtRevisions(files.root)
        revisions.stageProbe(original, test, "Probe", 8)
        assertEquals(KwgtProbeRollback.Restored, revisions.probeRollback(160, "Original", KwgtWidgetState(true, "Original"), 8))
        assertFalse(test.exists())
        assertTrue(original.exists())
    }

    private fun archives() = File(files.root, "160-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt").apply { writeText("original bytes") } to
        File(files.root, "160-60c87462-5406-42f3-8db6-fa8ebd14c953.kwgt").apply { writeText("probe bytes") }
}
