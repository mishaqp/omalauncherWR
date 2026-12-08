package dev.omalauncher.eta

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class EtaWorkshopTest {
    @get:Rule val folder = TemporaryFolder()

    private val notes = """
        app "workshop notes" {
          meta { owl: 8 }
          state note = "" persist
          Column {
            Input { text: note; onSubmit: note = value }
            Text { text: note }
          }
        }
    """.trimIndent()

    @Test fun previewDoesNotWriteToTheMenuAndAnUnreviewedRevisionCannotBePublished() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val project = files.fresh(EtaWorkshopKind.Program)
        val checked = etaCheckWorkshopSource(notes)
        val draft = files.save(project.copy(source = checked.source))
        assertEquals(checked.source, files.projects(EtaWorkshopKind.Program).single().source)
        assertTrue(menu.listFiles().orEmpty().isEmpty())
        val different = etaCheckWorkshopSource(notes.replace("workshop notes", "other notes"))
        assertThrows(IllegalArgumentException::class.java) { files.publish(draft, different.sha) }
        assertTrue(menu.listFiles().orEmpty().isEmpty())
    }

    @Test fun publishingUsesOneFileAndRefusesToOverwriteExternalChanges() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val checked = etaCheckWorkshopSource(notes)
        val draft = files.save(files.fresh(EtaWorkshopKind.Program).copy(source = checked.source))
        val first = files.publish(draft, checked.sha)
        val installed = menu.listFiles()!!.single()
        assertEquals(notes, installed.readText())
        val changed = etaCheckWorkshopSource(notes.replace("workshop notes", "a different title"))
        val next = files.save(first.copy(source = changed.source))
        val second = files.publish(next, changed.sha)
        assertEquals(installed, menu.listFiles()!!.single())
        assertEquals(changed.source, installed.readText())
        installed.writeText(notes)
        val further = etaCheckWorkshopSource(notes.replace("workshop notes", "third title"))
        val edit = files.save(second.copy(source = further.source))
        assertThrows(IllegalStateException::class.java) { files.publish(edit, further.sha) }
        assertEquals(notes, installed.readText())
    }

    @Test fun onlyLocalOwlAppsCanBecomeDrafts() {
        assertThrows(IllegalArgumentException::class.java) { etaCheckWorkshopSource(notes.replaceFirst("app", "face")) }
        assertThrows(IllegalArgumentException::class.java) { etaCheckWorkshopSource(notes.replace("owl: 8", "owl: 999")) }
        assertThrows(IllegalArgumentException::class.java) {
            etaCheckWorkshopSource(notes.replace("state note", "source external = cmd(\"uptime\")\nstate note"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            etaCheckWorkshopSource(notes.replace("Text { text: note }", "Text { text: note; onTap: url(\"https://example.com\") }"))
        }
    }

    @Test fun compilerFeedbackIsSentToTheModelBeforeAcceptingARepairedDraft() = runBlocking {
        val feedback = arrayListOf<Pair<String?, String?>>()
        val bad = notes.replace("Column {", "NotAnOwlNode {")
        val result = etaGenerateWorkshop { previous, diagnostic ->
            feedback += previous to diagnostic
            if (previous == null) "```owl\n$bad\n```" else "```owl\n$notes\n```"
        }
        assertEquals(notes, result.source)
        assertEquals(2, feedback.size)
        assertEquals(bad, feedback.last().first)
        assertTrue(feedback.last().second.orEmpty().contains("NotAnOwlNode"))
    }

    @Test fun repairStopsWhenTheModelStillReturnsInvalidSource() = runBlocking {
        var calls = 0
        val error = runCatching { etaGenerateWorkshop { _, _ -> calls++; "not OWL" } }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(2, calls)
    }

    @Test fun codexWorkshopRequestsAnEphemeralReadOnlyThreadAndRejectsAnUnsafeReply() {
        val wire = mutableListOf<JSONObject>()
        val protocol = EtaLocalCodexProtocol(workshopOnly = true) { wire += JSONObject(it) }
        protocol.open(null, "/root", "Return the app source")
        protocol.read(JSONObject().put("id", wire.last().getInt("id")).put("result", JSONObject()).toString())
        val params = wire.last().getJSONObject("params")
        assertEquals("thread/start", wire.last().getString("method"))
        assertEquals("read-only", params.getString("sandbox"))
        assertEquals("never", params.getString("approvalPolicy"))
        assertTrue(params.getBoolean("ephemeral"))
        val badThread = JSONObject().put("id", "0be3138e-c821-448d-8f4d-6afc19051ed9")
        val bad = JSONObject().put("thread", badThread).put("approvalPolicy", "never")
            .put("sandbox", JSONObject().put("type", "dangerFullAccess"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("permission_unavailable")),
            protocol.read(JSONObject().put("id", wire.last().getInt("id")).put("result", bad).toString()))
    }

    @Test fun learningExamplesCompileAsLocalAppsInThisBuild() {
        for (name in listOf("timer", "target-tap")) {
            val source = File("src/main/assets/eta-workshop/$name.owl").readText()
            val app = etaCheckWorkshopSource(source)
            assertTrue(app.program.name.isNotBlank())
            assertTrue(app.program.globals.any { it is dev.omalauncher.widgets.lang.Global.State && it.persist })
        }
    }

    @Test fun aModelCanOnlyRetrieveNamedBundledDocumentationPages() {
        val loaded = mutableListOf<String>()
        val docs = EtaWorkshopDocs { path -> loaded += path; "Guide $path" }
        assertEquals(emptyList<String>(), docs.requested("DOCS: ../api.md"))
        val pages = docs.requested("DOCS: handlers.md, expressions.md, nodes.md")
        assertEquals(listOf("handlers", "expressions"), pages)
        assertTrue("Guide widgets/docs/expressions.md" in docs.supplement(pages))
        assertEquals(listOf("widgets/docs/handlers.md", "widgets/docs/expressions.md"), loaded)
    }

    @Test fun workshopUsesBundledGameAndAudioGuidesWhenTheyAreRelevant() {
        val loaded = mutableListOf<String>()
        val docs = EtaWorkshopDocs { path -> loaded += path; "## Guide $path\nA local example" }
        val guide = docs.context(EtaWorkshopKind.Game, "Игра со звуком", "")
        assertTrue("widgets/docs/apps.md" in loaded)
        assertTrue("widgets/docs/drawing.md" in loaded)
        assertTrue("widgets/docs/handlers.md" in loaded)
        assertTrue(guide.contains("Guide widgets/docs/drawing.md"))
    }
}
