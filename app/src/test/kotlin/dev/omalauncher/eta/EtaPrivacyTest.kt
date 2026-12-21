package dev.omalauncher.eta

import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaPrivacyTest {
    private val ordinary = EtaPrivacyPolicy()
    private val developer = EtaPrivacyPolicy(EtaPrivacyProfile.Developer)

    @Test fun anOlderEditorCannotUndoANewerDenialOrChangeAnotherAccount() {
        val custom = EtaPrivacyPolicy(EtaPrivacyProfile.Custom)
        val outer = EtaPrivacySnapshot("owner", custom)
        val inner = EtaPrivacySnapshot("owner", custom)
        var stored = custom
        fun disable(editor: EtaPrivacySnapshot, owner: String, name: String) {
            if (editor.matches(owner, stored)) stored = editor.policy.copy(disabled = editor.policy.disabled + name)
        }
        disable(inner, "owner", ETA_TERMINAL_TEXT)
        disable(outer, "owner", ETA_WINDOW_IMAGE)
        assertEquals(setOf(ETA_TERMINAL_TEXT), stored.disabled)
        val refreshed = EtaPrivacySnapshot("owner", stored)
        disable(refreshed, "other", ETA_WINDOW_IMAGE)
        assertEquals(setOf(ETA_TERMINAL_TEXT), stored.disabled)
        disable(refreshed, "owner", ETA_WINDOW_IMAGE)
        assertEquals(setOf(ETA_TERMINAL_TEXT, ETA_WINDOW_IMAGE), stored.disabled)
    }

    @Test fun noProfileSilentlyAllowsCommandsPackageInstallsOrUnknownTools() {
        for (profile in EtaPrivacyProfile.entries) {
            val policy = EtaPrivacyPolicy(profile)
            for (name in listOf("arch_run", "arch_install_package", "new_tool")) {
                assertEquals(name, EtaPrivacyDecision.Confirm, policy.decision(name, JSONObject()))
            }
            assertEquals(EtaPrivacyDecision.Allow, policy.decision("workspace_state", JSONObject()))
        }
    }

    @Test fun developerOnlyCreatesNewRelativeFilesInTheSelectedProject() {
        val project = "/root/example"
        val file = JSONObject().put("path", "src/sample.txt")
        assertEquals(EtaPrivacyDecision.Confirm, ordinary.decision("arch_write_file", file, project))
        assertEquals(EtaPrivacyDecision.Confirm, developer.decision("arch_write_file", file))
        assertEquals(EtaPrivacyDecision.Allow, developer.decision("arch_write_file", file, project))
        for (args in listOf(
            JSONObject().put("path", "/etc/profile"),
            JSONObject().put("path", "../other"),
            JSONObject().put("path", ".profile"),
            JSONObject().put("path", "src/main").put("cwd", "/etc"),
            JSONObject().put("path", "src/main").put("base_sha256", "abc"),
        )) {
            assertEquals(EtaPrivacyDecision.Confirm, developer.decision("arch_write_file", args, project))
        }
    }

    @Test fun queuedWritesNeedTheSameAccountProjectAndSufficientApproval() {
        val project = "/root/example"
        val file = JSONObject().put("path", "src/sample.txt")
        val write = "arch_write_file"
        val automatic = EtaToolAuthorization("owner", project, confirmed = false)
        val confirmed = EtaToolAuthorization("owner", project, confirmed = true)
        fun decision(policy: EtaPrivacyPolicy) = policy.decision(write, file, project)
        assertTrue(automatic.permits("owner", project, decision(developer)))
        assertFalse(automatic.permits("owner", project, decision(ordinary)))
        val custom = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf("android_open_app"))
        assertFalse(automatic.permits("owner", project, decision(custom)))
        assertTrue(confirmed.permits("owner", project, decision(custom)))
        assertFalse(confirmed.permits("owner", project, decision(custom.copy(disabled = setOf(write)))))
        assertFalse(confirmed.permits("another", project, decision(ordinary)))
        assertFalse(confirmed.permits("owner", "/root/other", decision(ordinary)))
    }

    @Test fun secretsAreRejectedInPathsListsAndSelectedDirectories() {
        for (path in listOf("/root/.ssh/id_rsa", "test/.env.dev", "user.jks", ".aws/credentials", "/etc/shadow", ".codex/auth.json", "/proc/self/environ", ".git/config")) {
            assertEquals(EtaPrivacyDecision.Deny, developer.decision("arch_read_file", JSONObject().put("path", path)))
            val batch = JSONObject().put("paths", JSONArray(listOf("src/main", path)))
            assertEquals(EtaPrivacyDecision.Deny, ordinary.decision("arch_read_files", batch))
        }
        assertEquals(EtaPrivacyDecision.Deny, ordinary.decision("arch_search_files", JSONObject(), "/root/.ssh"))
        assertEquals(EtaPrivacyDecision.Deny, ordinary.decision("arch_search_files", JSONObject().put("cwd", ".gnupg")))
    }

    @Test fun projectReadsDoNotSilentlyExpandToHiddenPathsOrUnrelatedFolders() {
        val project = "/root/example"
        for (path in listOf("src/test.kt", "./src/test.kt", "/root/example/src/test.kt")) {
            assertEquals(EtaPrivacyDecision.Allow, ordinary.decision("arch_read_file", JSONObject().put("path", path), project))
        }
        for (path in listOf("../other", "/root/example-b/notes", ".config/app", "/etc/passwd")) {
            val files = JSONObject().put("paths", JSONArray(listOf("readme", path)))
            assertEquals(EtaPrivacyDecision.Confirm, developer.decision("arch_read_files", files, project))
            assertEquals(EtaPrivacyDecision.Confirm, ordinary.decision("arch_search_files", JSONObject().put("cwd", path), project))
        }
    }

    @Test fun customPermissionsDisableEquivalentCommandAccessButKeepIndependentTools() {
        val restricted = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf("arch_write_file", ETA_WINDOW_IMAGE))
        assertEquals(EtaPrivacyDecision.Deny, restricted.decision("arch_write_file", JSONObject()))
        assertEquals(EtaPrivacyDecision.Deny, restricted.decision("arch_run", JSONObject()))
        assertFalse(restricted.allowed(ETA_WINDOW_IMAGE))
        assertTrue(restricted.allowed(ETA_TERMINAL_TEXT))
        assertTrue(restricted.allowed("owl_write"))
    }

    @Test fun delegatedLauncherOperationsRespectSourceGrants() {
        val restricted = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf("android_open_app", "owl_write"))
        fun plan(vararg operations: String) = JSONArray(operations.map { JSONObject().put("op", it) })
        assertFalse(restricted.workspaceAllowed(plan("create", " owl ")))
        assertFalse(restricted.workspaceAllowed(plan("battery")))
        assertFalse(restricted.workspaceAllowed(plan("development")))
        assertTrue(restricted.workspaceAllowed(plan("create", "pin", "folder")))
        val readOnly = restricted.copy(disabled = setOf("workspace_change"))
        assertFalse(readOnly.workspaceAllowed(plan("pin")))
        for (obsolete in listOf("add", "open", "return", "split", "move", "swap", "float", "style")) {
            assertFalse(ordinary.workspaceAllowed(plan("create", obsolete)))
        }
        fun create(kind: String) = JSONArray().put(JSONObject().put("op", "create").put("kind", kind))
        assertTrue(restricted.workspaceAllowed(create("oml")))
        assertFalse(ordinary.workspaceAllowed(create("retired")))
        assertFalse(ordinary.workspaceAllowed(JSONArray()))
        assertFalse(ordinary.workspaceAllowed(JSONArray().put(7)))
        assertTrue(ordinary.workspaceAllowed(plan("development")))
    }

    @Test fun widgetContextRequiresTheExactVisibleOmlSource() {
        fun tile(stamp: Long = 1, page: Int = 1) = WidgetItem(WidgetSpec(File("clock.owl"), "Clock", page, 0, null, stamp = stamp))
        val selected = EtaWidgetSource(Screen.MAIN, tile())
        assertTrue(selected.matches(Screen.MAIN, 1, listOf(tile())))
        assertFalse(selected.matches(Screen.COVER, 1, listOf(tile())))
        assertFalse(selected.matches(Screen.MAIN, 2, listOf(tile())))
        assertFalse(selected.matches(Screen.MAIN, 1, listOf(tile(page = 2))))
        assertFalse(selected.matches(Screen.MAIN, 1, listOf(tile(stamp = 2))))
        assertFalse(selected.matches(Screen.MAIN, 1, listOf(tile(), tile())))
        assertFalse(selected.matches(Screen.MAIN, 1, listOf(Shortcut("clock.owl", 1, "Clock"))))
        assertFalse(selected.matches(Screen.MAIN, 1, emptyList()))
    }

    @Test fun terminalSelectionIsBoundedAndRedactedBeforeReview() {
        assertNull(etaTerminalExcerpt("-----BEGIN PRIVATE KEY-----\nnever share"))
        assertNull(etaTerminalExcerpt("  \t\n"))
        val marker = String(Character.toChars(0xE0061))
        assertEquals("[redacted]\nOK", etaTerminalExcerpt("tok${marker}en=never\nOK"))
        assertNull(etaTerminalExcerpt("-----BEGIN PRI${marker}VATE KEY-----\nnever share"))
        val content = "build complete\napi_key=never\ntok\u200ben=never\nhttps://user:never@example.org\nOK"
        assertEquals("build complete\n[redacted]\n[redacted]\n[redacted]\nOK", etaTerminalExcerpt(content))
        val recent = etaTerminalExcerpt((1..80).joinToString("\n") { "row $it" })
        assertEquals(48, recent?.lines()?.size)
        assertEquals("row 33", recent?.lines()?.first())
        assertEquals("last line", etaTerminalExcerpt("password=" + "a b ".repeat(2000) + "\nlast line"))
    }

    @Test fun revokingAContextSourceAlsoAppliesToItsDraftCopies() {
        val excerpt = EtaAttachment.Text("${ETA_TERMINAL_PREFIX}2.txt", "build completed")
        val crop = EtaAttachment.Image("${ETA_WINDOW_PREFIX}2.jpg", byteArrayOf(1))
        val policy = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf(ETA_TERMINAL_TEXT))
        assertFalse(policy.allowed(requireNotNull(excerpt.copy().privacySource())))
        assertTrue(policy.allowed(requireNotNull(crop.copy().privacySource())))
        assertNull(excerpt.copy(name = "release.txt").privacySource())
        assertNull(crop.copy(name = "reference.jpg").privacySource())
    }

    @Test fun approvedWindowIsNotAutomaticallySharedAgainEvenOnContinuation() {
        val capture = EtaAttachment.Image("${ETA_WINDOW_PREFIX}1.jpg", byteArrayOf(1))
        val messages = listOf(EtaMessage("user", "Создай экран как на картинке", attachmentNames = listOf(capture.name)))
        val draft = EtaDraft(text = "Продолжай")
        for (interrupted in listOf(false, true)) {
            val implicit = etaDraftFiles(draft, messages, listOf(capture), interrupted, true)
            assertFalse(implicit.includesReference)
            assertTrue(implicit.items.isEmpty())
            val explicit = etaDraftFiles(draft.copy(referenceOverride = true), messages, listOf(capture), interrupted, true)
            assertTrue(explicit.includesReference)
            assertEquals(listOf(capture), explicit.items)
        }
    }
}
