package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopDraftTest {
    @get:Rule val folder = TemporaryFolder()
    private val model = EtaWorkshopModel.Api("CODEX:sample", "Sample")

    @Test fun textSurvivesProcessRestartPerProjectButNeverBecomesProjectHistory() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val (first, second) = coroutineScope {
            val session = EtaWorkshopSession(files, this)
            val a = session.newProject(EtaWorkshopKind.Program).id
            val b = session.newProject(EtaWorkshopKind.Widget).id
            repeat(60) { session.draft(a, "draft $it") }
            session.draft(b, "  line 1\nline 2  ")
            a to b
        }
        val fresh = EtaWorkshopSession(files, this)
        fresh.load()
        assertEquals("draft 59", fresh.state(first)?.draft)
        assertEquals("  line 1\nline 2  ", fresh.state(second)?.draft)
        assertFalse(files.open(first)!!.encode().toString().contains("draft 59"))
        coroutineScope {
            val session = EtaWorkshopSession(files, this)
            session.load()
            session.draft(first, "")
            session.draft(second, "send this")
            session.send(second, model, "send this", { lease() }) { _, _, _ -> EtaWorkshopReply.Answer("done") }!!.join()
        }
        val reopened = EtaWorkshopSession(files, this)
        reopened.load()
        assertEquals("", reopened.state(first)?.draft)
        assertEquals("", reopened.state(second)?.draft)
    }

    @Test fun newerTextWinsOverSendCompletionAndFailedStartsKeepText() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val ids = coroutineScope {
            val session = EtaWorkshopSession(files, this)
            val ids = (1..3).map { session.newProject(EtaWorkshopKind.Program).id }
            ids.forEach { session.draft(it, "question") }
            session.send(ids[0], model, "question", { null }) { _, _, _ -> error("no lease") }
            for (id in ids.drop(1)) {
                val job = session.send(id, model, "question", { lease() }) { _, _, _ ->
                    if (id == ids.last()) error("failed")
                    EtaWorkshopReply.Answer("ok")
                }!!
                session.draft(id, "next message")
                job.join()
            }
            ids
        }
        val reopened = EtaWorkshopSession(files, this)
        reopened.load()
        assertEquals(listOf("question", "next message", "next message"), ids.map { reopened.state(it)?.draft })
    }

    @Test fun failedSendDoesNotBringBackTextTheUserExplicitlyCleared() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val id = session.newProject(EtaWorkshopKind.Program).id
        session.draft(id, "old message")
        session.send(id, model, "old message", { lease() }) { _, _, _ ->
            session.draft(id, "new message")
            session.draft(id, "")
            error("offline")
        }!!.join()
        assertEquals("", session.state(id)!!.draft)
        val reopened = EtaWorkshopSession(files, this)
        reopened.load()
        assertEquals("", reopened.state(id)!!.draft)
    }

    @Test fun checkpointedRequestIsNotRestoredAsAnUnsentMessage() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val project = files.fresh(EtaWorkshopKind.Widget).forModel(model)
            .withMessage(EtaWorkshopMessageKind.User, "make a clock").copy(pending = true)
        files.writeDraft(project.id, " make a clock ")
        files.save(project)
        val fresh = EtaWorkshopSession(files, this)
        fresh.load()
        assertEquals("", fresh.state(project.id)!!.draft)
        assertTrue(fresh.recoverDraft(project.id))
    }

    private fun lease() = EtaRunLease(CompletableDeferred(true), {}) {}
}
