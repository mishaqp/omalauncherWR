package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class EtaWorkshopMediaTest {
    @get:Rule val folder = TemporaryFolder()

    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")
    private val model = EtaWorkshopModel.Api("CODEX:example", "Example")

    @Test fun anImportedImageIsEmbeddedInTheExactFileReviewedInPreview() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val new = files.fresh(EtaWorkshopKind.Game)
        val asset = EtaWorkshopImage.imported("sprite.png", png)
        files.writeImage(new.id, asset)
        val source = sourceUsing(asset.ref.symbol)
        val project = files.save(new.copy(source = source, assets = listOf(asset.ref)))
        val checked = files.check(project)
        assertArrayEquals(png, checked.program.asset(asset.ref.symbol))
        assertFalse(checked.source.contains("base64"))
        assertTrue(menu.listFiles().orEmpty().isEmpty())
        files.publish(project, checked.sha)
        val installed = File(menu, project.fileName).readText()
        assertEquals(checked.installSource, installed)
        assertArrayEquals(png, Compiler.compile(installed).asset(asset.ref.symbol))
    }

    @Test fun missingImageCannotPublishAnUnreviewedFallback() {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val new = files.fresh(EtaWorkshopKind.Game)
        val asset = EtaWorkshopImage.imported("sprite.png", png)
        val project = files.save(new.copy(assets = listOf(asset.ref), source = sourceUsing(asset.ref.symbol)))
        assertThrows(IllegalArgumentException::class.java) { files.check(project) }
    }

    @Test fun rollbackRestoresAssetAndDraftButKeepsTheInstalledVersionUntilConfirmed() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val new = files.fresh(EtaWorkshopKind.Game)
        val asset = EtaWorkshopImage.imported("sprite.png", png)
        files.writeImage(new.id, asset)
        val original = files.save(new.copy(title = "Sprite game", assets = listOf(asset.ref), source = sourceUsing(asset.ref.symbol)))
        val plain = original.revised(etaCheckWorkshopSource("""app "Plain" { meta { owl: 8 }; Text { text: "Plain" } }"""))
        files.save(plain)
        val installed = files.publish(plain, files.check(plain).sha)
        val restored = files.restorePrevious(installed)
        val preview = files.check(restored)
        assertArrayEquals(png, preview.program.asset(asset.ref.symbol))
        assertEquals("Sprite game", restored.title)
        assertEquals(installed.publishedSha, restored.publishedSha)
        assertTrue(File(menu, restored.fileName).readText().contains("Plain"))
        files.publish(restored, preview.sha)
        assertTrue(File(menu, restored.fileName).readText().contains("Sprite game"))
    }

    @Test fun screenshotAndResourceStaySeparateAcrossTheSendAndReload() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val project = session.newProject(EtaWorkshopKind.Program)
        val screenshot = EtaAttachment.Image("reference.jpg", byteArrayOf(1, 2, 3))
        val resource = EtaWorkshopImage.imported("sprite.png", png)
        session.attachScreenshot(project.id, screenshot)
        session.attachAsset(project.id, resource)
        session.send(project.id, model, "Use both", { EtaRunLease(CompletableDeferred(true), {}) {} }) { snapshot, _, _ ->
            val turn = snapshot.messages.last()
            assertEquals(listOf("reference.jpg"), turn.images.map { it.name })
            assertEquals(listOf(resource.ref), turn.projectImages)
            assertEquals(listOf("sprite.png"), snapshot.assets.map { it.name })
            assertArrayEquals(screenshot.jpeg, files.readImage(project.id, turn.images.single()))
            EtaWorkshopReply.Question("Where should the sprite go?")
        }!!.join()
        val reloaded = files.open(project.id)!!
        assertEquals(listOf("reference.jpg"), reloaded.messages.first().images.map { it.name })
        assertEquals(resource.ref, reloaded.assets.single())
    }

    @Test fun upgradeReadsExistingUnversionedWorkshopProjects() {
        val privateDir = folder.newFolder()
        val files = EtaWorkshopFiles(privateDir, folder.newFolder())
        val old = files.fresh(EtaWorkshopKind.Program)
        val legacy = """app "Notes" { meta { owl: 8 }; Text { text: "Notes" } }"""
        File(privateDir, "${old.id}.json").writeText(JSONObject().put("kind", "Program").put("source", legacy).put("title", "Notes").toString())
        val checked = files.check(files.open(old.id)!!)
        assertEquals("Notes", checked.program.name)
        assertEquals(legacy, checked.installSource)
    }

    private fun sourceUsing(symbol: String) = """
        app "Sprite game" {
          meta { owl: 8 }
          Image { src: $symbol; height: 100 }
        }
    """.trimIndent()
}
