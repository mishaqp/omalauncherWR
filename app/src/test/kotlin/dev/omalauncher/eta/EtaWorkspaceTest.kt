package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class EtaWorkspaceTest {
    @Test fun editingAPlanDoesNotChangeTheOriginalOrDropItsDestination() {
        val template = etaLocalActions("development", 1)
        val edited = etaRevisePlan(template, "https://developer.android.com/")
        assertFalse(template.getJSONObject(0).has("url"))
        assertEquals("https://developer.android.com/", edited.getJSONObject(0).getString("url"))
        val app = etaLocalActions("owl app", 1)
        app.getJSONObject(0).put("page", 3)
        val next = etaRevisePlan(app, ETA_BATTERY).getJSONObject(0)
        assertEquals(3, next.getInt("page"))
        assertEquals(ETA_BATTERY, next.getString("source"))
        assertEquals(ETA_SAMPLE_APP, app.getJSONObject(0).getString("source"))
    }

    @Test fun delayedCompileObservesTheSelectedDesktopWithoutCloningUnchangedWidgets() {
        val spec = dev.omalauncher.widgets.WidgetSpec(java.io.File("monitor.owl"), "RAM", 1, 0, null)
        assertSame(spec, spec.withPlacement(null))
        assertSame(spec, spec.withPlacement(1))
        assertEquals(3, spec.withPlacement(3).page)
    }

    @Test fun localPresetsRunThroughTheRestrictedCompiler() {
        assertEquals(OwlKind.App, etaCompileWorkspaceOwl(ETA_SAMPLE_APP).kind)
        assertEquals(OwlKind.Widget, etaCompileWorkspaceOwl(ETA_MONITOR).kind)
        assertEquals(OwlKind.Widget, etaCompileWorkspaceOwl(ETA_BATTERY).kind)
        assertThrows(IllegalArgumentException::class.java) { etaCompileWorkspaceOwl(ETA_MONITOR + "\n") }
        assertThrows(dev.omalauncher.widgets.lang.CompileError::class.java) { etaCompileWorkspaceOwl(ETA_BATTERY.replace("android.battery", "android.system")) }
    }

    @Test fun aliasesAndExplicitPlansSelectTheSameActions() {
        assertEquals(etaLocalActions("Батарея", 3).toString(), etaLocalActions("""{"op":"battery","page":3}""", 4).toString())
        assertEquals(etaLocalActions("development", 1).toString(), etaLocalActions("разработка", 2).toString())
        assertEquals("oml", etaLocalActions("OML", 1).getJSONObject(0).getString("kind"))
        assertEquals("owl", etaLocalActions("owl app", 2).getJSONObject(0).getString("op"))
        assertEquals(2, etaLocalActions("""[{"op":"create"},{"op":"pin"}]""", 1).length())
        assertThrows(IllegalArgumentException::class.java) { etaLocalActions("""{"op":"create"} {"op":"move"}""", 1) }
        assertThrows(IllegalArgumentException::class.java) { etaLocalActions("a".repeat(96001), 1) }
    }

    @Test fun compactSnapshotsDoNotReturnIconsOrWidgetContentsByDefault() {
        val diff = EtaWorkspaceDiff()
        val snapshot = JSONObject("""{"page":1,"pages":[{"page":1,"kind":"oml","icons":["org.private"]},{"page":2,"kind":"oml","widgets":[{"kind":"web"}]}]}""")
        val overview = diff.encode(snapshot, null, null, false)
        val rev = overview.getString("revision")
        assertFalse(overview.toString().contains("org.private"))
        assertFalse(overview.has("usage"))
        assertEquals(1, overview.getJSONArray("pages").getJSONObject(1).getInt("widgets"))
        assertTrue(diff.matches(rev) { snapshot })
        val cached = diff.encode(snapshot, null, rev, false)
        assertTrue(cached.getBoolean("unchanged"))
        assertFalse(cached.has("pages"))
        snapshot.getJSONArray("pages").remove(1)
        assertFalse(diff.matches(rev) { snapshot })
        val delta = diff.encode(snapshot, null, rev, true)
        assertEquals(0, delta.getJSONArray("pages").length())
        assertEquals(2, delta.getJSONArray("removed").getInt(0))
        val usage = delta.getString("usage")
        for (operation in listOf("kind=oml", "pin page", "folder page", "android_open_app", "arch_open_app")) {
            assertTrue(usage.contains(operation))
        }
        assertFalse(usage.contains("slot"))
        assertTrue(diff.encode(snapshot, 1, rev, false).toString().contains("org.private"))
    }

    @Test fun uncertainWorkspaceWritesDoNotReplay() {
        val name = "workspace_change"
        val args = JSONObject().put("actions", JSONArray().put(JSONObject().put("op", "create")))
        val key = etaCallKey(name, args)
        val guard = EtaToolLoopGuard()
        guard.receipt(key, name, JSONObject().put("ok", true))
        assertEquals("ALREADY_EXECUTED", guard.replayCode(key, name))
        guard.receipt("other", name, null)
        assertEquals("OUTCOME_UNKNOWN", guard.replayCode("next", name))
        assertNull(guard.replayCode("read", "workspace_state"))
    }

    @Test fun rollbackOnlyDeletesTheExactApprovedBytes() {
        val dir = Files.createTempDirectory("workspace-test").toFile()
        try {
            val image = EtaAttachment.Image("test.jpg", byteArrayOf())
            val preview = EtaWidgetPreview(image, "", false, null, sha256Hex(ETA_BATTERY.toByteArray()))
            val asset = EtaWorkspaceFile(ETA_BATTERY, OwlKind.Widget, preview)
            asset.publish(dir)
            val file = dir.resolve(asset.name)
            assertTrue(asset.unchanged(dir))
            file.appendText("\n")
            assertFalse(asset.unchanged(dir))
            assertThrows(IllegalArgumentException::class.java) { asset.remove(dir) }
            assertTrue(file.isFile)
            file.writeText(ETA_BATTERY)
            asset.remove(dir)
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
