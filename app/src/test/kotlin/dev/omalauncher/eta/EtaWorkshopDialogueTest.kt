package dev.omalauncher.eta

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class EtaWorkshopDialogueTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = """
        app "Shifts" {
            meta { owl: 8 }
            Text { text: "Two days on" }
        }
    """.trimIndent()
    private val model = EtaWorkshopModel.Api("CODEX:example", "Example", EtaReasoningEffort.HIGH)

    @Test fun leavingTheDialogueKeepsTheTurnRunningAndSavesTheResult() = runBlocking {
        val privateDir = folder.newFolder()
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(privateDir, menu)
        val session = EtaWorkshopSession(files, this)
        val project = session.newProject(EtaWorkshopKind.Program)
        val response = CompletableDeferred<EtaWorkshopReply>()
        val finished = CompletableDeferred<EtaRunOutcome>()
        val started = CompletableDeferred<Unit>()
        lateinit var job: Job
        val screen = launch {
            job = checkNotNull(session.send(project.id, model, "Build a shifts calendar", { _ -> lease(finished) }) { snapshot, _, _ ->
                assertEquals("Build a shifts calendar", snapshot.messages.last().text)
                assertEquals(model, snapshot.model)
                started.complete(Unit)
                response.await()
            })
            CompletableDeferred<Unit>().await()
        }
        withTimeout(3_000) { started.await() }
        screen.cancel()
        assertTrue(job.isActive)
        response.complete(EtaWorkshopReply.Build(etaCheckWorkshopSource(source), "Calendar ready"))
        withTimeout(3_000) { job.join() }
        assertEquals(EtaRunOutcome.Completed, finished.await())
        val saved = files.open(project.id)!!
        assertEquals(source, saved.source)
        assertEquals(listOf("Build a shifts calendar", "Calendar ready"), saved.messages.map { it.text })
        assertEquals(model, saved.model)
        assertFalse(File(menu, saved.fileName).exists())
    }

    @Test fun clarificationFinishesWorkAndAnswerContinuesTheSameProject() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val id = session.newProject(EtaWorkshopKind.Program).id
        val waiting = CompletableDeferred<EtaRunOutcome>()
        session.send(id, model, "Make a schedule", { lease(waiting) }) { _, _, _ ->
            etaWorkshopReply { _, _ -> "QUESTION: Which shift pattern?" }
        }!!.join()
        assertEquals(EtaRunOutcome.NeedsInput, waiting.await())
        assertNull(session.state(id)?.checked)
        session.send(id, model, "Two days on, two off", { lease(CompletableDeferred()) }) { snapshot, _, _ ->
            assertEquals(listOf("Make a schedule", "Which shift pattern?", "Two days on, two off"), snapshot.messages.map { it.text })
            etaWorkshopReply { _, _ -> "Calendar ready\n\n```owl\n$source\n```" }
        }!!.join()
        assertEquals(source, files.open(id)?.source)
    }

    @Test fun stoppingARevisionKeepsTheLastValidDraftAndPersistsTheStop() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val initial = files.save(files.fresh(EtaWorkshopKind.Program).copy(source = source, title = "Shifts"))
        val session = EtaWorkshopSession(files, this)
        session.load()
        val began = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<EtaRunOutcome>()
        val job = session.send(initial.id, model, "Change the result", { lease(finished) }) { _, _, _ ->
            began.complete(Unit)
            CompletableDeferred<EtaWorkshopReply>().await()
        }!!
        withTimeout(3_000) { began.await() }
        session.stop(initial.id)
        withTimeout(3_000) { job.join() }
        assertEquals(EtaRunOutcome.Stopped, finished.await())
        assertEquals(source, files.open(initial.id)?.source)
        assertEquals(EtaWorkshopMessageKind.Stopped, files.open(initial.id)?.messages?.last()?.kind)
        assertFalse(File(menu, initial.fileName).exists())
    }

    @Test fun openingAnOldDraftNeedsNoMigrationAndKeepsItsSource() {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val id = files.save(files.fresh(EtaWorkshopKind.Program).copy(source = source)).id
        assertEquals(source, files.open(id)?.source)
        assertTrue(files.open(id)!!.messages.isEmpty())
    }

    @Test fun missingAndroidPromotionDoesNotCallTheModel() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val id = session.newProject(EtaWorkshopKind.Game).id
        val finished = CompletableDeferred<EtaRunOutcome>()
        val failedLease = EtaRunLease(CompletableDeferred(false), {}) { finished.complete(it) }
        session.send(id, model, "A game", { failedLease }) { _, _, _ -> throw AssertionError("The model must not be called") }!!.join()
        assertEquals(EtaRunOutcome.Failed, finished.await())
        assertEquals(EtaWorkshopMessageKind.Failed, files.open(id)?.messages?.last()?.kind)
    }

    @Test fun openRouterOnlyOffersEffortForModelsAdvertisingIt() {
        val data = JSONObject("""{"data":[
            {"id":"qwen/qwen4-max","supported_parameters":["reasoning","reasoning_effort"]},
            {"id":"vendor/basic","supported_parameters":["include_reasoning","reasoning"]},
            {"id":"vendor/unlisted"}
        ]}""")
        assertEquals(setOf("qwen/qwen4-max"), etaOpenRouterReasoningModels(data))
    }

    private fun lease(finished: CompletableDeferred<EtaRunOutcome>) =
        EtaRunLease(CompletableDeferred(true), {}) { finished.complete(it) }
}
