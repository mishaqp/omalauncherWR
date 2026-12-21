package dev.omalauncher.eta

import dev.omalauncher.backup.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaBackupWorkshopTest {
    @get:Rule val tmp = TemporaryFolder()

    private val picture = EtaWorkshopImage.imported("tile.png", Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="))
    private val shot = EtaWorkshopImage.imported("screen.jpg", byteArrayOf(-1, -40, -1, 0, -1, -39))
    private val widget = """widget "Private draft" { Text { text: "Hello" } }"""
    private val earlier = """widget "Photograph" { Image { src: ${picture.ref.symbol}; height: 80 } }"""
    private val parts = setOf(BackupPart.Eta, BackupPart.EtaWorkshop)
    private val password = "workshop password"

    private class Vault(root: File, private val blobs: MutableMap<String, ByteArray>) : EtaPrivateFiles {
        private val folder = root.resolve(ETA_WORKSHOP_MEDIA)
        override fun read(name: String, maxBytes: Int) = folder.resolve(name).takeIf { it.isFile }?.readText()?.let(blobs::get)
        override fun write(name: String, bytes: ByteArray) {
            val token = UUID.randomUUID().toString()
            blobs[token] = bytes
            folder.mkdirs()
            folder.resolve(name).writeText(token)
        }
        override fun delete(name: String) { folder.resolve(name).delete() }
        override fun names() = folder.list().orEmpty().toList()
        override fun <T> locked(action: () -> T) = action()
    }

    private inner class Device : PrefsAccess {
        val root = tmp.newFolder()
        val eta = tmp.newFolder()
        val blobs = mutableMapOf<String, ByteArray>()
        val vault = Vault(eta, blobs)
        val menu = root.resolve("widgets")
        val dir = root.resolve(ETA_WORKSHOP_DIR)
        val files = EtaWorkshopFiles(dir, menu, vault)
        val backup = EtaBackupWorkshop(root, eta, vault) { require(etaRasterAttachment(null, null, it)) }
        val swap = BackupSwap(root, this, eta)

        override fun read(name: String) = emptyMap<String, Any>()
        override fun change(name: String, remove: Set<String>, put: Map<String, Any>) = Unit

        fun stage(archive: ByteArray) {
            swap.staging.mkdirs()
            assertEquals(parts, BackupFile.unpack(archive.inputStream(), swap.staging, 73).parts)
            swap.prepareEta { staging ->
                val restore = backup.Restore(staging, Vault(staging, blobs))
                EtaBackupStream.read(swap.staging.resolve(BackupFile.ETA), password, false, workshop = true) { path, time, data ->
                    assertEquals(ETA_WORKSHOP_DIR, path.substringBefore('/'))
                    restore.add(path.substringAfter('/'), time, data)
                }
                restore.finish()
            }
            swap.commit()
        }
    }

    private fun archive(device: Device): ByteArray {
        val encrypted = tmp.newFile()
        EtaBackupStream.write(encrypted, password, false, workshop = true, produce = device.backup::export)
        assertThrows(NotABackup::class.java) {
            EtaBackupStream.read(encrypted, password, false) { _, _, _ -> fail() }
        }
        val payload = encrypted.readBytes().decodeToString()
        assertFalse(payload.contains("Private draft"))
        assertFalse(payload.contains("screen.jpg"))
        val buffer = ByteArrayOutputStream()
        BackupFile.write(buffer, device.root, emptyMap(), BackupInfo(73, "WR.73", 1, parts), lockedEta = encrypted)
        return buffer.toByteArray()
    }

    private fun Device.create(): EtaWorkshopProject {
        val project = files.fresh(EtaWorkshopKind.Widget)
        files.writeImage(project.id, picture)
        files.writeImage(project.id, shot)
        files.writeImage(project.id, EtaWorkshopImage.imported("unused.png", byteArrayOf(42)))
        return files.save(project.copy(source = widget, title = "Private draft", assets = listOf(picture.ref),
            revisions = listOf(EtaWorkshopRevision(earlier, "Photograph")), model = EtaWorkshopModel.Api("secret binding", "Api"),
            messages = listOf(EtaWorkshopMessage(EtaWorkshopMessageKind.User, "Edit", listOf(shot.ref), listOf(picture.ref))),
            pending = true, publishedSha = "a".repeat(64)))
    }

    @Test fun encryptedProjectsRoundTripThroughTheLauncherSwapWithoutPublicationOrReplay() {
        val source = Device()
        val project = source.files.save(source.create().copy(usage = EtaWorkshopUsage(3, 2, 300)))
        val second = source.files.save(source.files.fresh(EtaWorkshopKind.Game).withMessage(EtaWorkshopMessageKind.Question, "Which game?"))
        assertTrue(source.backup.size() > 0)
        assertEquals(0L, BackupFile.size(source.root, BackupPart.EtaWorkshop))
        val copy = archive(source)
        val target = Device()
        target.stage(copy)
        assertNull(target.files.open(project.id))
        assertTrue(target.vault.names().isEmpty())
        assertEquals(SwapOutcome.Imported, target.swap.apply())
        val restored = target.files.open(project.id)!!
        assertEquals(project.copy(model = null, publishedSha = null, pending = false, usage = EtaWorkshopUsage())
            .withMessage(EtaWorkshopMessageKind.Interrupted), restored)
        assertEquals(second, target.files.open(second.id))
        assertEquals(2, target.vault.names().size)
        assertArrayEquals(shot.bytes, target.files.readImage(project.id, shot.ref))
        assertArrayEquals(picture.bytes, target.files.check(restored, restored.revisions.single().source).program.asset(picture.ref.symbol))
        assertFalse(target.menu.exists())
        val local = target.files.save(restored.copy(title = "Keep this edit"))
        target.stage(copy)
        assertEquals(SwapOutcome.Imported, target.swap.apply())
        assertEquals(local, target.files.open(local.id))
        assertEquals(2, target.blobs.size)
    }

    @Test fun aConcurrentProjectOrMediaFilePreventsTheWholeImport() {
        val source = Device()
        val project = source.create()
        val copy = archive(source)
        val target = Device()
        target.stage(copy)
        val local = target.files.save(project.copy(assets = emptyList(), title = "Mine"))
        assertEquals(SwapOutcome.Failed, target.swap.apply())
        assertEquals(local, target.files.open(project.id))
        assertTrue(target.vault.names().isEmpty())
        val other = Device()
        other.stage(copy)
        other.files.writeImage(project.id, picture)
        assertEquals(SwapOutcome.Failed, other.swap.apply())
        assertArrayEquals(picture.bytes, other.files.readImage(project.id, picture.ref))
        assertNull(other.files.open(project.id))
        assertEquals(1, other.vault.names().size)
    }

    @Test fun rejectsUnsafeMetadataCodeAndUnexpectedOrDamagedImages() {
        val device = Device()
        val draft = device.files.fresh(EtaWorkshopKind.Widget).copy(source = widget)
        val file = "${draft.id}.json"
        val image = "${draft.id}-${picture.ref.id}.image"
        fun restoring() = tmp.newFolder().let { device.backup.Restore(it, Vault(it, device.blobs)) }
        fun EtaWorkshopProject.data() = encode().toString().toByteArray()
        val unsafe = """widget "Unsafe" { Text { text: "X"; onTap: url("https://example.com") } }"""
        for (invalid in listOf(
            draft.copy(source = unsafe),
            draft.copy(revisions = listOf(EtaWorkshopRevision(unsafe, "Unsafe"))),
            draft.copy(assets = listOf(picture.ref.copy(id = "../image"))),
            draft.copy(pending = true),
            draft.copy(usage = EtaWorkshopUsage(1, 1, 5)),
            draft.copy(model = EtaWorkshopModel.Api("forged", "Api")),
            draft.copy(publishedSha = "a".repeat(64)),
        )) assertThrows(IllegalArgumentException::class.java) { restoring().add(file, 0, invalid.data()) }
        assertThrows(IllegalArgumentException::class.java) { restoring().add("../$file", 0, draft.data()) }
        assertThrows(IllegalArgumentException::class.java) { restoring().add(image, 0, picture.bytes) }
        fun incomplete() = restoring().apply { add(file, 0, draft.copy(assets = listOf(picture.ref)).data()) }
        assertThrows(NotABackup::class.java) { incomplete().finish() }
        assertThrows(IllegalArgumentException::class.java) { incomplete().add(image, 0, shot.bytes) }
        assertThrows(IllegalArgumentException::class.java) { incomplete().add("../$image", 0, picture.bytes) }
        assertTrue(device.vault.names().isEmpty())
        assertTrue(device.files.projects().isEmpty())
    }

    @Test fun refusesUnprotectedProjectsAndSymlinkTargets() {
        val source = Device()
        source.create()
        assertThrows(IllegalArgumentException::class.java) {
            BackupFile.write(ByteArrayOutputStream(), source.root, emptyMap(), BackupInfo(73, "WR.73", 1, setOf(BackupPart.EtaWorkshop)))
        }
        val target = Device()
        target.stage(archive(source))
        val outside = tmp.newFolder()
        Files.createSymbolicLink(target.dir.toPath(), outside.toPath())
        assertEquals(SwapOutcome.Failed, target.swap.apply())
        assertTrue(outside.list().orEmpty().isEmpty())
        assertTrue(target.vault.names().isEmpty())
    }

    @Test fun anAppRestoredWithoutHomeCanBePreviewedWithItsImageButIsNotInstalled() {
        val source = Device()
        val app = source.files.fresh(EtaWorkshopKind.Program)
        val code = """app "Photo" { meta { owl: 8 }; Image { src: ${picture.ref.symbol}; height: 80 } }"""
        source.files.writeImage(app.id, picture)
        val original = source.files.save(app.copy(source = code, assets = listOf(picture.ref), title = "Photo"))
        val target = Device()
        target.stage(archive(source))
        assertEquals(SwapOutcome.Imported, target.swap.apply())
        val restored = target.files.open(original.id)!!
        assertEquals(original, restored)
        assertArrayEquals(picture.bytes, target.files.check(restored).program.asset(picture.ref.symbol))
        assertFalse(target.menu.exists())
    }

    @Test fun workshopBackupsStripAndRejectInstalledWidgetBindings() {
        val source = Device()
        val origin = EtaWorkshopOrigin("personal.owl", widget)
        val saved = source.files.save(source.files.fresh(EtaWorkshopKind.Widget).copy(source = widget,
            installed = origin, publishedSha = dev.omalauncher.widgets.lang.sha256Hex(widget.toByteArray())))
        val target = Device()
        target.stage(archive(source))
        assertEquals(SwapOutcome.Imported, target.swap.apply())
        val restored = target.files.open(saved.id)!!
        assertNull(restored.installed)
        assertNull(restored.publishedSha)
        assertNotEquals(origin.fileName, restored.fileName)
        val forged = restored.encode().put("installed", origin.encode()).toString().toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            target.backup.Restore(tmp.newFolder(), target.vault).add("${restored.id}.json", 0L, forged)
        }
    }

    @Test fun projectMessagesStayOutOfUnencryptedAndAutomaticBackups() {
        assertFalse(BackupContents.savesFile("$ETA_WORKSHOP_DIR/${UUID.randomUUID()}.json"))
        val xml = File("src/main/res/xml")
        val legacy = xml.resolve("backup_rules.xml").readText()
        val current = xml.resolve("data_extraction_rules.xml").readText()
        for (section in listOf(legacy, current.substringBefore("</cloud-backup>"), current.substringAfter("<device-transfer>"))) {
            assertTrue("""<exclude domain="file" path="$ETA_WORKSHOP_DIR" />""" in section)
        }
    }
}
