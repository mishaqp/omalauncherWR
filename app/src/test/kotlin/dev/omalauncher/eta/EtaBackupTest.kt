package dev.omalauncher.eta

import dev.omalauncher.backup.BackupFile
import dev.omalauncher.backup.BackupInfo
import dev.omalauncher.backup.BackupPart
import dev.omalauncher.backup.EtaBackupStream
import dev.omalauncher.backup.NotABackup
import dev.omalauncher.backup.WrongPassword
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID

class EtaBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val secret = "sample-credential-123"
    private val profile = EtaConfig(secret, "chat", EtaProviderId.OPENAI)
    private val empty = EtaProfiles(null, emptyList())
    private val source = EtaProfiles(profile.profileKey, listOf(profile, profile.copy(model = "other")))
    private val password = "моя копия 69"

    @Test fun readsAnEncryptedExportFromWr72BeforeWorkshopBackups() {
        val archive = tmp.newFile()
        archive.writeBytes(Base64.getMimeDecoder().decode("""
            ANB7ImRhdGEiOnsic2FsdCI6IlhZSVZHbHdBMTBVTXhId3pVT0IzdHc9PSIsImRhdGEiOiJWRFpO
            TUFKaWVsdU5ib1VzT2ZRSVYxMHJOVEhockc1UWdJZkw1Q3YxTTcxMjdoeFhuaUxVYjd6RmF4THdP
            YlhYWWlsVXRnMkIyYUFtdXZGdTNLbDRwa1FqWS95bU02eDBlYlprK3NJPSIsIml2IjoiSUJjQ1V3
            NE5PVkJQWTdVeCIsIml0ZXJhdGlvbnMiOjYwMDAwMH0sInYiOjF9AAAALjFgdNy/lhQbMrSvR5XD
            IDYvu0oS+YUCJVih6p0774p46HyGntfYiKf4KW5ZVWgAAAAQ+kAdTZKKsbanY5511TrnMQ==
        """))
        val records = mutableListOf<String>()
        EtaBackupStream.read(archive, "legacy backup test", keys = false) { path, _, data ->
            records += path
            assertEquals(empty, empty.restoreModels(data, false))
        }
        assertEquals(listOf("models"), records)
    }

    @Test fun noKeyPreservesModelsWithoutGrantingAnUnrelatedAccountAccess() {
        val raw = source.portableModels(false)
        assertFalse(raw.decodeToString().contains(secret))
        val fresh = empty.restoreModels(raw, false)
        val restored = EtaProfilesCodec.decode(EtaProfilesCodec.encode(fresh))
        assertTrue(restored.profiles.isEmpty())
        val another = EtaConfig("unrelated-user-secret", profile.model, profile.provider)
        val wrong = EtaProfiles(another.profileKey, listOf(another)).relink(restored.pending)
        assertEquals(listOf(another), wrong.profiles)
        val reconnected = EtaProfiles(profile.profileKey, listOf(profile)).relink(wrong.pending)
        assertEquals(source, reconnected)
    }

    @Test fun explicitKeysRestoreTheOriginalBindingButNeverReplaceAnotherKey() {
        val raw = source.portableModels(true)
        assertEquals(source, empty.restoreModels(raw, true))
        assertThrows(IllegalArgumentException::class.java) { empty.restoreModels(raw, false) }
        val other = profile.copy(apiKey = "other-key-credential")
        val merged = EtaProfiles(other.profileKey, listOf(other)).restoreModels(raw, true)
        assertEquals(other, merged.active)
        assertEquals(listOf(other), merged.profiles)
        assertFalse(EtaProfilesCodec.encode(merged).contains(secret))
    }

    @Test fun customModelsOnlyRelinkToTheRightHostAndCodexSessionsNeverTravel() {
        val custom = EtaConfig(secret, "custom", EtaProviderId.CUSTOM, baseUrl = "https://example.com/v1")
        val session = EtaCodexSession("account-id", "subject-id", "oauth-access", "oauth-refresh", 123)
        val codex = EtaConfig("", "gpt-5.3-codex", EtaProviderId.CODEX, session)
        val portable = EtaProfiles(custom.profileKey, listOf(custom, codex)).portableModels(true)
        for (marker in listOf("oauth-access", "oauth-refresh", "subject-id", "account-id")) {
            assertFalse(portable.decodeToString().contains(marker))
        }
        val restored = empty.restoreModels(portable, true)
        assertEquals(custom, restored.active)
        assertEquals(1, restored.pending.size)
        val changed = portable.decodeToString().replace("example.com", "elsewhere.example").toByteArray()
        assertThrows(IllegalArgumentException::class.java) { empty.restoreModels(changed, true) }
        val unrelated = custom.copy(model = "other", baseUrl = "https://other.example/v1")
        val merged = EtaProfiles(null, listOf(unrelated)).restoreModels(EtaProfiles(null, listOf(custom)).portableModels(false), false)
        assertEquals(listOf(unrelated), merged.profiles)
    }

    @Test fun encryptedContainerRejectsTamperWrongPasswordAndMissingEnd() {
        val file = tmp.newFile()
        val data = source.portableModels(true)
        EtaBackupStream.write(file, password, true) { emit ->
            emit("models", 0L, data)
            emit("history.bin/legacy", 5L, "private text".toByteArray())
        }
        val parts = setOf(BackupPart.Eta, BackupPart.EtaKeys)
        val bytes = ByteArrayOutputStream().also {
            BackupFile.write(it, tmp.root, emptyMap(), BackupInfo(207, "2.0.0-oml.69", 9, parts), lockedEta = file)
        }.toByteArray()
        val target = tmp.newFolder()
        assertEquals(parts, BackupFile.unpack(bytes.inputStream(), target, 207).parts)
        val copy = target.resolve(BackupFile.ETA)
        val cipher = copy.readBytes()
        assertFalse(cipher.decodeToString().contains(secret))
        assertFalse(cipher.decodeToString().contains("private text"))
        val seen = mutableListOf<String>()
        EtaBackupStream.read(copy, password, true) { name, time, raw ->
            seen += name
            if (name == "models") assertArrayEquals(data, raw) else assertEquals(5L, time)
        }
        assertEquals(listOf("models", "history.bin/legacy"), seen)
        fun read(pass: String, keys: Boolean = true) = EtaBackupStream.read(copy, pass, keys) { _, _, _ -> }
        assertThrows(WrongPassword::class.java) { read("wrong-password") }
        assertThrows(WrongPassword::class.java) { read("") }
        assertThrows(NotABackup::class.java) { read(password, false) }
        copy.writeBytes(cipher.copyOf(cipher.size - 20))
        assertThrows(NotABackup::class.java) { read(password) }
        copy.writeBytes(cipher.also { it[it.lastIndex - 24] = (it[it.lastIndex - 24].toInt() xor 1).toByte() })
        assertThrows(NotABackup::class.java) { read(password) }
    }

    @Test fun backupNeverRestoresRunningTurnsOrAccessAndNeverOverwritesLocalChats() {
        fun open(files: MutableMap<String, String>) = EtaConversationArchive("history.bin",
            { name, _ -> files[name] }, { name, text -> files[name] = text }, { files.remove(it) })
        val original = open(mutableMapOf())
        val id = UUID.randomUUID().toString()
        val local = EtaLocalChat(threadId = UUID.randomUUID().toString(), restoreCliPermissions = true, fullArchAccess = true)
        val messages = listOf(EtaMessage("user", "question"), EtaMessage("assistant", "answer"))
        original.save(id, null, messages, inFlight = true, localCodex = local, initialWorkspace = "/home/alarm")
        original.setPinned(id, true)
        val api = UUID.randomUUID().toString()
        original.save(api, null, messages, profileKey = profile.conversationKey)
        val archive = open(mutableMapOf())
        fun restore() {
            val importer = archive.ImportChats()
            original.exportChats({ 0L }) { name, _, bytes ->
                assertFalse(bytes.decodeToString().contains(requireNotNull(local.threadId)))
                assertFalse(bytes.decodeToString().contains("full_arch_access"))
                importer.add(name.substringAfter('/'), bytes)
            }
            importer.finish()
        }
        restore()
        val restored = archive.history(id)
        assertEquals(messages, restored.messages)
        assertEquals(EtaLocalChat(), restored.localCodex)
        assertFalse(restored.inFlight)
        assertEquals("/home/alarm", restored.workspace)
        assertTrue(archive.conversations().first { it.id == id }.pinned)
        assertEquals(profile.conversationKey, archive.history(api).profileKey)
        val newer = messages + EtaMessage("user", "keep this")
        archive.save(id, restored.revision, newer)
        restore()
        assertEquals(newer, archive.history(id).messages)
        assertEquals(2, archive.conversations().size)
    }

    @Test fun grantsDiagnosticsAndRecoveryJournalsAreNotPortable() {
        val personal = "personal-" + etaPersonalDigest("user")
        assertTrue(etaPortableNote(personal, "commands.bin"))
        for (scope in listOf("diagnostics-v1", "access-v1", "turn-evidence-v1", "codex-restart-v1", "../$personal", "drafts-v1")) {
            assertFalse(etaPortableNote(scope, "commands.bin"))
        }
        assertFalse(etaPortableNote(personal, "../profiles.bin"))
        assertFalse(etaPortableNote(personal, "config.bin"))
    }
}
