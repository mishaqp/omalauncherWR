package dev.omalauncher.eta

import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopStudioTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun shortPanesReserveSpaceForTheWidgetAndTheComposerEvenWhenControlsOverflow() {
        for (height in 80..800 step 5) {
            val pane = EtaWorkshopPaneHeights(height.dp)
            val rendered = height.dp - pane.previewFooter - pane.previewControls
            assertTrue(rendered >= height.dp * .25f)
            assertTrue(pane.draft >= 48.dp)
            val timeline = height.dp - pane.draft - 5.dp - pane.chatPanel * 2
            assertTrue(timeline > 0.dp)
        }
        val tall = EtaWorkshopPaneHeights(600.dp)
        assertTrue(tall.previewControls >= 82.dp)
        assertTrue(tall.draft >= 133.dp)
        assertTrue(tall.chatPanel >= 100.dp)
    }

    @Test fun newProjectCanBeReopenedBeforeTheFirstSaveOrModelRequest() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val blank = EtaWorkshopSession(files, this).newProject(EtaWorkshopKind.Game)
        val reopened = EtaWorkshopSession(files, this)
        reopened.load()
        assertEquals(blank, reopened.state(blank.id)?.project)
        assertTrue(menu.list()!!.isEmpty())
    }

    @Test fun versionViewerLoadsEvenWithNoHistory() {
        Class.forName("dev.omalauncher.eta.EtaWorkshopEditorVersionsKt", false, javaClass.classLoader)
    }

    @Test fun everyOfflineExampleCreatesAReopenableProjectWithoutRunningTheModel() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val session = EtaWorkshopSession(files, this)
        for (kind in EtaWorkshopKind.entries) {
            val project = session.sample(kind) { File("src/main/assets", it).inputStream() }
            assertEquals(kind, project.kind)
            assertEquals(project, files.open(project.id))
            assertEquals(kind == EtaWorkshopKind.Widget, files.check(project).program.kind == dev.omalauncher.widgets.lang.OwlKind.Widget)
            assertTrue(project.messages.isEmpty())
            assertNull(project.publishedSha)
            assertTrue(etaWorkshopInstructions(kind).contains(if (kind == EtaWorkshopKind.Widget) "widget \"name\"" else "app \"name\""))
        }
        assertEquals(3, files.projects().size)
        assertTrue(menu.listFiles()!!.isEmpty())
    }

    @Test fun remixKeepsResourcesButHasItsOwnSourceAndStorageWithoutSendingPrivateHistory() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val image = EtaWorkshopImage.imported("project.jpg", byteArrayOf(42, 17, 7))
        val new = files.fresh(EtaWorkshopKind.Widget)
        files.writeImage(new.id, image)
        val original = files.save(new.revised(files.check(new, ETA_BATTERY)).copy(assets = listOf(image.ref))
            .withMessage(EtaWorkshopMessageKind.User, "private text"))
        val published = files.publish(original, files.check(original).sha)
        val copy = EtaWorkshopSession(files, this).remix(published)
        assertNotEquals(copy.fileName, original.fileName)
        assertNotEquals(copy.title, original.title)
        assertEquals(published, files.open(original.id))
        assertEquals(ETA_BATTERY, File(menu, published.fileName).readText())
        assertNull(copy.publishedSha)
        assertNull(copy.model)
        assertTrue(copy.messages.isEmpty())
        assertArrayEquals(image.bytes, files.readImage(copy.id, image.ref))
        assertEquals(1, menu.list()!!.size)
    }

    @Test fun editFailureAndRestoringAVersionNeverPublishOrEraseWorkingSource() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val session = EtaWorkshopSession(files, this)
        val project = session.sample(EtaWorkshopKind.Widget) { error("No asset file needed") }
        val id = project.id
        session.saveCode(id, "not an OWL project")!!.join()
        assertNotNull(session.state(id)!!.saveError)
        assertEquals(project, files.open(id))
        val revised = project.source.replace("3x2", "4x2")
        session.saveCode(id, revised)!!.join()
        assertNull(session.state(id)!!.saveError)
        assertEquals(revised, files.open(id)!!.source)
        assertEquals(EtaWorkshopMessageKind.Saved, files.open(id)!!.messages.last().kind)
        session.restoreRevision(id, 0)!!.join()
        assertEquals(project.source, files.open(id)!!.source)
        assertEquals(revised, files.open(id)!!.revisions.single().source)
        assertTrue(menu.listFiles()!!.isEmpty())
    }

    @Test fun switchingAccountsKeepsPrivateDialogueLocalEvenAfterReloadOrImport() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val config = EtaConfig("first-key", "example")
        fun profile(item: EtaConfig) = EtaWorkshopModel.Api(item.conversationKey, item.modelLabel)
        val a = profile(config)
        val b = profile(config.copy(apiKey = "second-key"))
        val local = files.save(files.fresh(EtaWorkshopKind.Game).forModel(a)
            .withMessage(EtaWorkshopMessageKind.User, "private question")
            .withMessage(EtaWorkshopMessageKind.Question, "which color?"))
        assertEquals(0, local.forModel(profile(config.copy(model = "other"))).contextStart)
        assertEquals(2, local.copy(model = null).forModel(a).contextStart)
        val session = EtaWorkshopSession(files, this)
        session.load()
        session.model(local.id, b)!!.join()
        val saved = files.open(local.id)!!
        assertEquals(b, saved.model)
        assertEquals(2, saved.contextStart)
        val next = saved.forModel(b).withMessage(EtaWorkshopMessageKind.User, "new task")
        assertEquals(listOf("new task"), next.messages.drop(next.contextStart).map { it.text })
        assertEquals(local.messages, next.messages.take(2))
    }

    @Test fun providerRejectionPreservesTheRequestWithoutReplayingIt() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val initial = session.sample(EtaWorkshopKind.Widget) { error("No asset file needed") }
        val model = EtaWorkshopModel.Api("example", "local")
        val image = EtaAttachment.Image("reference.jpg", byteArrayOf(1, 2, 3))
        assertTrue(session.attachScreenshot(initial.id, image))
        var calls = 0
        session.send(initial.id, model, "use this", { EtaRunLease(CompletableDeferred(true), {}) {} }) { _, _, _ ->
            calls++
            throw IllegalStateException("HTTP 415")
        }!!.join()
        val current = session.state(initial.id)!!
        assertEquals(1, calls)
        assertEquals("use this", current.draft)
        assertEquals(listOf(image), current.screenshots)
        assertEquals("HTTP 415", current.project.messages.last().text)
        assertEquals(initial.source, current.project.source)
        assertFalse(files.open(initial.id)!!.pending)
    }

    @Test fun saturatedConversationStillAcceptsACompleteTurn() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val full = files.save(files.fresh(EtaWorkshopKind.Widget).copy(messages =
            List(ETA_WORKSHOP_MESSAGE_LIMIT) { EtaWorkshopMessage(EtaWorkshopMessageKind.Assistant, "message $it") }))
        val session = EtaWorkshopSession(files, this)
        session.load()
        val model = EtaWorkshopModel.Api("example", "local")
        session.send(full.id, model, "one more", { EtaRunLease(CompletableDeferred(true), {}) {} }) { snapshot, _, _ ->
            EtaWorkshopReply.Build(files.check(snapshot, ETA_BATTERY), "ready")
        }!!.join()
        val result = files.open(full.id)!!
        assertFalse(result.pending)
        assertEquals(ETA_WORKSHOP_MESSAGE_LIMIT, result.messages.size)
        assertEquals(ETA_WORKSHOP_MESSAGE_LIMIT - 2, result.contextStart)
        assertEquals(listOf("one more", "ready"), result.messages.takeLast(2).map { it.text })
        assertEquals(ETA_BATTERY, result.source)
    }
}
