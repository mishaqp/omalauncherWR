package dev.omalauncher.eta

import dev.omalauncher.widgets.TileContent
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
        fun plan(vararg operations: String) = JSONArray(operations.map { JSONObject().put("op", it).put("slot", 0) })
        assertFalse(restricted.workspaceAllowed(plan("add", " owl ")) { _, _ -> null })
        assertFalse(restricted.workspaceAllowed(plan("battery")) { _, _ -> null })
        assertFalse(restricted.workspaceAllowed(plan("open")) { _, _ -> TileContent.Android })
        assertFalse(restricted.workspaceAllowed(plan("open")) { _, _ -> null })
        assertTrue(restricted.workspaceAllowed(plan("open")) { _, _ -> TileContent.Linux })
        assertTrue(restricted.workspaceAllowed(plan("move")) { _, _ -> null })
        val readOnly = restricted.copy(disabled = setOf("workspace_change"))
        assertFalse(readOnly.workspaceAllowed(plan("move")) { _, _ -> null })
    }

    @Test fun terminalSelectionIsBoundedAndRedactedBeforeReview() {
        assertNull(etaTerminalExcerpt("-----BEGIN PRIVATE KEY-----\nnever share"))
        assertNull(etaTerminalExcerpt("  \t\n"))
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
