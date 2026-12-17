package dev.omalauncher.eta

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaPersonalTest {
    private class Files : EtaPrivateFiles {
        val storage = mutableMapOf<String, ByteArray>()
        val reads = mutableListOf<String>()
        override fun read(name: String, maxBytes: Int): ByteArray? {
            check(Thread.holdsLock(this))
            reads += name
            return storage[name]?.also { if (it.size > maxBytes) throw IOException() }
        }
        override fun write(name: String, bytes: ByteArray) {
            check(Thread.holdsLock(this))
            storage[name] = bytes
        }
        override fun delete(name: String) {
            check(Thread.holdsLock(this))
            storage.remove(name)
        }
        override fun names() = storage.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
    }

    private val personal = Files()
    private val projects = Files()
    private val library = EtaPersonalLibrary(personal, projects)

    @Test fun scopesFollowRecipientAndIgnoreModelNamesAndShortLivedTokens() {
        fun identity(config: EtaConfig) = etaPersonalDigest(requireNotNull(config.conversationKey.etaRecipient()))
        val api = EtaConfig("secret", "same")
        assertEquals(identity(api), identity(api.copy(model = "changed")))
        assertNotEquals(identity(api), identity(api.copy(apiKey = "another")))
        assertNotEquals(identity(api), identity(api.copy(baseUrl = "https://local.example")))
        val auth = EtaCodexSession("account", "user", "access", "refresh", 1)
        val chat = EtaConfig("", "same", EtaProviderId.CODEX, auth)
        assertEquals(identity(chat), identity(chat.copy(codex = auth.copy(accessToken = "rotated"))))
        assertNotEquals(identity(chat), identity(chat.copy(codex = auth.copy(subject = "other"))))
    }

    @Test fun onlyLoadsTheAccountDesktopAndProjectForThisTurn() {
        library.update(EtaNoteScope.User, "a", "/p", "", "Use metric")
        library.update(EtaNoteScope.Workspace, "a", "/p", "", "Editor")
        library.update(EtaNoteScope.Workspace, "b", "/p", "", "Tablet")
        library.update(EtaNoteScope.Project, "a", "/p", "", "Use Kotlin")
        library.update(EtaNoteScope.Project, "a", "/other", "", "Release")
        library.commands.replace(null, EtaSavedCommand(title = "Private", body = "Confidential"))
        personal.reads.clear()
        projects.reads.clear()
        val restored = EtaPersonalLibrary(personal, projects)
        assertEquals("[User] Use metric\n[Workspace] Editor\n[Project] Use Kotlin", restored.context("a", "/p"))
        assertEquals(2, personal.reads.size)
        assertFalse(personal.reads.contains("commands.bin"))
        assertEquals(1, projects.reads.size)
        assertEquals("[User] Use metric\n[Workspace] Tablet\n[Project] Release", restored.context("b", "/other"))
        assertEquals("[User] Use metric", restored.context("", "/another"))
        assertEquals("", EtaPersonalLibrary(Files(), Files()).context("a", "/p"))
        assertTrue(personal.storage.keys.none { "Editor" in it || "/p" in it })
    }

    @Test fun deduplicatesDeletesAndRefusesStaleMemoryChanges() {
        library.update(EtaNoteScope.User, "", "/p", "", "Common")
        library.update(EtaNoteScope.Project, "", "/p", "", "Common")
        assertEquals("[User] Common", library.context("", "/p"))
        assertThrows(EtaPersonalConflict::class.java) {
            library.update(EtaNoteScope.User, "", "/p", "", "Lost update")
        }
        assertThrows(IllegalArgumentException::class.java) {
            library.update(EtaNoteScope.Workspace, "", "/p", "", "Missing desk")
        }
        library.update(EtaNoteScope.User, "", "/p", "Common", "")
        assertEquals("Common", library.context("", "/p"))
        library.update(EtaNoteScope.Project, "", "/p", "Common", "")
        assertEquals("", library.context("", "/p"))
    }

    @Test fun migratedPageIdsKeepTheirExistingOwnerNotesWithoutBindingOtherPages() {
        val page = "bc4b39fb-97b8-4908-9067-3f9f15532ddc"
        val before = "main/$page"
        library.update(EtaNoteScope.Workspace, before, "/project", "", "Workspace note")
        val key = etaDesktopNoteKey("main", page, null)
        assertEquals(before, key)
        assertEquals("Workspace note", library.read(EtaNoteScope.Workspace, key, "/project"))
        assertEquals("", library.read(EtaNoteScope.Workspace, etaDesktopNoteKey("cover", page, null), "/project"))
        assertEquals("", etaDesktopNoteKey("main", null, null))
        assertEquals("main/face.owl", etaDesktopNoteKey("main", null, "face.owl"))
        assertEquals(before, etaDesktopNoteKey("main", page, "other.owl"))
    }

    @Test fun savedSequencesRemainInOrderUntilExplicitlyRunOrDeleted() {
        val command = EtaSavedCommand(title = "План", body = """[{"op":"create","kind":"oml"},{"op":"pin","page":0}]""", local = true)
        val draft = EtaSavedCommand(title = "Chat", body = "Review", favorite = true)
        val commands = library.commands
        commands.replace(null, draft)
        commands.replace(null, command)
        assertEquals(listOf(draft, command), EtaSavedCommands(personal).list())
        val steps = etaLocalActions(command.body, 1)
        assertEquals("create", steps.getJSONObject(0).getString("op"))
        assertEquals("pin", steps.getJSONObject(1).getString("op"))
        val edited = command.copy(title = "Build")
        commands.requireCurrent(command)
        commands.replace(command, edited)
        assertThrows(EtaPersonalConflict::class.java) { commands.requireCurrent(command) }
        commands.requireCurrent(edited)
        assertFalse(edited.toString().contains(edited.body))
        assertThrows(EtaPersonalConflict::class.java) { commands.replace(command, null) }
        assertThrows(EtaPersonalConflict::class.java) { commands.replace(null, edited) }
        assertEquals(listOf(draft), commands.replace(edited, null))
        assertTrue(commands.replace(draft, null).isEmpty())
        assertTrue(personal.storage.isEmpty())
    }

    @Test fun malformedLibraryIsNeverOverwrittenOrExecuted() {
        assertFalse(etaScenarioIdValid("../../../"))
        assertFalse(etaScenarioIdValid("1-1-1-1-1"))
        assertFalse(EtaSavedCommand(title = "x", body = "ф".repeat(2001)).valid)
        assertFalse(EtaSavedCommand(title = "x\ny", body = "ok").valid)
        val row = EtaSavedCommand(title = "x", body = "ok")
        library.commands.replace(null, row)
        val name = personal.storage.keys.single()
        val malformed = JSONObject(personal.storage.getValue(name).decodeToString())
        malformed.getJSONArray("data").getJSONObject(0).put("local", "true")
        val bad = malformed.toString().encodeToByteArray()
        personal.storage[name] = bad
        assertThrows(Exception::class.java) { library.commands.replace(row, null) }
        assertArrayEquals(bad, personal.storage[name])
    }
}
