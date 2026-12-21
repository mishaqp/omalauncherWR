package dev.omalauncher.eta

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopWorkflowTest {
    @get:Rule val folder = TemporaryFolder()
    private val api = EtaWorkshopModel.Api("example", "Local")

    @Test fun markSelectsTheMeasuredLabelWithoutNeedingAnImageOrReplacingADraft() {
        val label = EtaWorkshopVisualLabel(EtaWorkshopTextSite(13, 6), listOf(Rect(5f, 64f, 39f, 96f)))
        val report = EtaWorkshopVisualReport(null, 200, 320, listOf(label))
        fun tap(x: Float, y: Float) = listOf(EtaImageStroke(listOf(EtaImagePoint(x, y))))
        assertEquals(13, etaWorkshopSelection(tap(.12f, .25f), report))
        assertNull(etaWorkshopSelection(tap(.96f, .22f), report))
        assertNull(etaWorkshopSelection(tap(.12f, .25f), null))
        assertNull(etaWorkshopSelection(emptyList(), report))
        assertEquals("larger number\nline 13", etaWorkshopSuggestedDraft("larger number", "line 13"))
        assertNull(etaWorkshopSuggestedDraft("a".repeat(4095), "line 13"))
    }

    @Test fun interruptedRequestCanBeRecoveredLocallyOnceWithVerifiedAttachmentsAndWithoutSending() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val image = EtaWorkshopImage.imported("reference.jpg", byteArrayOf(11, 72))
        val seed = files.fresh(EtaWorkshopKind.Widget).forModel(api)
        files.writeImage(seed.id, image)
        val pending = files.save(seed.withMessage(EtaWorkshopMessageKind.User, "make a clock", listOf(image.ref))
            .copy(pending = true))
        val session = EtaWorkshopSession(files, this)
        session.load()
        assertTrue(session.state(seed.id)!!.draft.isEmpty())
        assertTrue(session.recoverDraft(seed.id))
        assertFalse(session.recoverDraft(seed.id))
        val restored = session.state(seed.id)!!
        assertEquals("make a clock", restored.draft)
        assertArrayEquals(image.bytes, restored.screenshots.single().jpeg)
        assertEquals(EtaWorkshopMessageKind.Interrupted, restored.project.messages.last().kind)
        assertNull(restored.stage)
        assertEquals(pending, files.open(seed.id))
        assertTrue(menu.listFiles()!!.isEmpty())
    }

    @Test fun missingImageOrDifferentProfileNeverRecoversAPartialRequest() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val image = EtaWorkshopImage.imported("private.jpg", byteArrayOf(34, 20))
        val seed = files.fresh(EtaWorkshopKind.Widget).forModel(api)
        files.save(seed.withMessage(EtaWorkshopMessageKind.User, "old account", listOf(image.ref)).copy(pending = true))
        val session = EtaWorkshopSession(files, this)
        session.load()
        assertFalse(session.recoverDraft(seed.id))
        assertEquals("", session.state(seed.id)!!.draft)
        session.model(seed.id, EtaWorkshopModel.Api("second", "Local"))!!.join()
        files.writeImage(seed.id, image)
        assertFalse(session.recoverDraft(seed.id))
        assertTrue(session.state(seed.id)!!.screenshots.isEmpty())
    }

    @Test fun boundedRuntimeRepairCountsBothRepliesAndOnlyStoresCheckedSource() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val project = session.newProject(EtaWorkshopKind.Program)
        val first = """app "Test" { meta { owl: 34 }; Text { text: alpha(screenWidth, 1) } }"""
        val second = """app "Test" { meta { owl: 34 }; Text { text: "ready" } }"""
        val completion = CompletableDeferred<EtaRunOutcome>()
        session.send(project.id, api, "build", { EtaRunLease(CompletableDeferred(true), {}) { completion.complete(it) } }) { snapshot, _, _ ->
            etaTestWorkshopReply(check = { session.check(snapshot, it) }) { old, error ->
                session.recordUsage(project.id, EtaWorkshopUsage(1, 1, 72))
                if (old == null) first else {
                    assertEquals(first, old)
                    assertTrue(error.orEmpty().contains("alpha"))
                    second
                }
            }
        }!!.join()
        assertEquals(EtaRunOutcome.Completed, completion.await())
        val result = files.open(project.id)!!
        assertEquals(second, result.source)
        assertTrue(result.revisions.isEmpty())
        assertEquals(EtaWorkshopUsage(2, 2, 144), result.usage)
        assertNull(result.publishedSha)
        assertFalse(result.pending)
    }

    @Test fun projectPicturesMustStillExistToRecoverAndAreRequiredAgainOnRetry() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val image = EtaWorkshopImage.imported("a".repeat(127) + " .png", byteArrayOf(91, 24))
        val seed = files.fresh(EtaWorkshopKind.Game).forModel(api)
        files.save(seed.withMessage(EtaWorkshopMessageKind.User, "use the picture", projectImages = listOf(image.ref))
            .copy(assets = listOf(image.ref), pending = true))
        val session = EtaWorkshopSession(files, this)
        session.load()
        assertFalse(session.recoverDraft(seed.id))
        files.writeImage(seed.id, image)
        assertTrue(session.recoverDraft(seed.id))
        assertEquals(image.ref, session.state(seed.id)!!.resources.single().ref)
        session.send(seed.id, api, "use the picture", { EtaRunLease(CompletableDeferred(true), {}) {} }) { snapshot, _, _ ->
            assertEquals(listOf(image.ref), snapshot.messages.last().projectImages)
            assertEquals(listOf(image.ref), snapshot.assets)
            throw IllegalStateException("HTTP 503")
        }!!.join()
        assertEquals(image.ref, session.state(seed.id)!!.resources.single().ref)
        assertEquals("use the picture", session.state(seed.id)!!.draft)
    }

    @Test fun reattachingASavedPictureRequiresItAgainAndKeepsRecoveryIntact() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val image = EtaWorkshopImage.imported("a".repeat(127) + " .png", byteArrayOf(91, 24))
        val seed = files.fresh(EtaWorkshopKind.Game).forModel(api)
        files.writeImage(seed.id, image)
        files.save(seed.copy(assets = listOf(image.ref)))
        val session = EtaWorkshopSession(files, this)
        session.load()
        val renamed = EtaWorkshopImage.imported("copy.jpg", image.bytes)
        assertTrue(session.attachAsset(seed.id, renamed))
        assertTrue(session.attachAsset(seed.id, image))
        assertEquals(listOf(image.ref), session.state(seed.id)!!.resources.map { it.ref })
        session.send(seed.id, api, "use it again", { EtaRunLease(CompletableDeferred(true), {}) {} }) { snapshot, _, _ ->
            assertEquals(listOf(image.ref), snapshot.messages.last().projectImages)
            assertEquals(listOf(image.ref), snapshot.assets)
            throw IllegalStateException("HTTP 503")
        }!!.join()
        val reopened = EtaWorkshopSession(files, this)
        reopened.load()
        assertTrue(reopened.recoverDraft(seed.id))
        assertEquals(image.ref, reopened.state(seed.id)!!.resources.single().ref)
        assertArrayEquals(image.bytes, reopened.state(seed.id)!!.resources.single().bytes)
    }

    @Test fun failedRepairKeepsInstalledFilesAndDraftIntact() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val session = EtaWorkshopSession(files, this)
        val current = session.sample(EtaWorkshopKind.Widget) { error("unexpected asset") }
        var requests = 0
        session.send(current.id, api, "edit", { EtaRunLease(CompletableDeferred(true), {}) {} }) { snapshot, _, _ ->
            etaTestWorkshopReply(check = { session.check(snapshot, it) }) { _, _ ->
                requests++
                """widget "Test" { meta { owl: 34 }; Text { text: alpha(tileWidth, 1) } }"""
            }
        }!!.join()
        assertEquals(2, requests)
        assertEquals(current.source, files.open(current.id)!!.source)
        assertEquals("edit", session.state(current.id)!!.draft)
        assertEquals(EtaWorkshopMessageKind.Failed, session.state(current.id)!!.project.messages.last().kind)
        assertTrue(menu.listFiles()!!.isEmpty())
    }
}
