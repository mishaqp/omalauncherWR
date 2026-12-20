package dev.omalauncher.eta

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaCompletionProofTest {
    @get:Rule val temporary = TemporaryFolder()
    private val project = "/root/work"
    private val root by lazy { temporary.newFolder("project") }
    private val widgets by lazy { temporary.newFolder("widgets") }
    private val disk = EtaRecoveryStorage({ path ->
        when {
            path == project -> root
            path.startsWith("$project/") -> File(root, path.removePrefix("$project/"))
            else -> null
        }
    })

    private fun write(id: Int, path: String, value: String, tool: String = "arch_write_file") =
        EtaRecoveryStep("turn:a:$id", tool, EtaToolStatus.Done, listOf(EtaRecoveryFile(path, etaRecoverySha256(value.toByteArray()))))

    private fun proof(vararg steps: EtaRecoveryStep, uncertain: Boolean = false) =
        etaCompletionProof(steps.toList(), project, disk, widgets, uncertain)

    @Test fun changedAndMissingWritesCannotBeReportedAsCompleted() {
        val step = write(1, "$project/report.md", "done")
        val path = File(root, "report.md")
        path.writeText("done")
        assertEquals(EtaCompletionProof(matched = 1), proof(step))
        path.writeText("other")
        assertEquals(EtaCompletionProof(conflicts = 1), proof(step))
        assertTrue(proof(step).needsReview)
        assertTrue(path.delete())
        assertTrue(proof(step).needsReview)
        assertEquals(EtaRunOutcome.NeedsInput, proof(step).outcome)
    }

    @Test fun aNewerUnreadableFileIsNotCountedAsAnEarlierMatchingVersion() {
        val old = write(1, "$project/file", "old")
        val recent = old.copy(id = "turn:a:2", files = listOf(EtaRecoveryFile("$project/file")))
        File(root, "file").writeText("old")
        assertEquals(EtaCompletionProof(unverified = 1), proof(old, recent))
    }

    @Test fun oneCliEditCanReportMoreThanOneFile() {
        val a = write(1, "$project/a", "first", "fileChange")
        val b = write(1, "$project/b", "second", "fileChange")
        File(root, "a").writeText("first")
        File(root, "b").writeText("second")
        val change = a.copy(files = a.files + b.files)
        assertEquals(EtaCompletionProof(matched = 2), proof(change))
        File(root, "b").writeText("changed later")
        assertEquals(EtaCompletionProof(matched = 1, conflicts = 1), proof(change))
    }

    @Test fun onlyLastSuccessfulWritePerPathCountsAndUncertainEffectsSurvive() {
        File(root, "f").writeText("two")
        val first = write(1, "$project/f", "one")
        val second = write(2, "$project/f", "two")
        val rejected = first.copy(id = "turn:a:3", status = EtaToolStatus.Failed)
        assertEquals(EtaCompletionProof(matched = 1), proof(first, second, rejected))
        assertTrue(proof(first, second, uncertain = true).needsReview)
        assertEquals(EtaRunOutcome.NeedsInput, proof(uncertain = true).outcome)
        assertEquals(EtaRunOutcome.Completed, proof().outcome)
        assertFalse(proof(rejected).needsReview)
        assertFalse(proof(EtaRecoveryStep("turn:a:1", "arch_run", EtaToolStatus.Done)).hasChecks)
    }

    @Test fun nativeOwlIsVerifiedFromTheWidgetDirectoryIndependentlyOfTheProjectOrProot() {
        val name = "clock.owl"
        val saved = write(1, EtaWorkspace.WIDGETS + "/" + name, "clock", "owl_write")
        File(widgets, name).writeText("clock")
        assertEquals(EtaCompletionProof(matched = 1), proof(saved))
        File(widgets, name).writeText("changed outside the task")
        assertTrue(proof(saved).needsReview)
        assertEquals(0, proof(write(2, "$project/../clock.owl", "clock")).matched)
        assertEquals(0, proof(write(3, "$project/clock.owl", "clock", "owl_write")).matched)
    }

    @Test fun proofIsBoundedAndDoesNotPublishFileNamesOrModelTextInTaskHistory() {
        val task = EtaTaskRecord("chat", null, "owner", "turn", 1, EtaRunOutcome.NeedsInput)
        val pending = task.copy(proof = EtaCompletionProof(matched = 2, conflicts = 1, unverified = 3, uncertain = true))
        assertEquals(pending, restoreEtaTasks(etaTaskArchive(listOf(pending))).single())
        assertNull(restoreEtaTasks(etaTaskArchive(listOf(task))).single().proof)
        val damaged = task.json().put("proof", org.json.JSONObject().put("matched", -3))
        assertNull(restoreEtaTasks(org.json.JSONArray().put(damaged).toString()).single().proof)
        val many = (0..31).map { write(it, "$project/file$it", "hello") }
        assertEquals(16, proof(*many.toTypedArray()).conflicts)
        assertEquals(16, proof(*many.toTypedArray()).unverified)
    }
}
