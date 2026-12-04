package dev.omalauncher.eta

import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.widgets.KwgtDraft
import dev.omalauncher.widgets.KwgtPlacementIdentity
import dev.omalauncher.widgets.KwgtWidgetState
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.lang.Json
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EtaKwgtInspectTest {
    @get:Rule val folder = TemporaryFolder()

    private val host = KwgtPlacementIdentity(41, Screen.COVER, -2, "aurora.owl", "Часы и батарея")
    private val presetTitle = "Будильник 18:00"

    private fun archive(id: Int, stamped: Boolean = true): File {
        val file = File(folder.root, "$id-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        val recipe = JSONObject("""{"title":"$presetTitle","width":320,"height":120,"layers":[{"type":"clock"}]}""")
        val preset = EtaKwgtRecipe.build(null, recipe, emptyMap())
        file.outputStream().use { KwgtDraft.packNative(null, preset.toString().toByteArray(), it, file.name.takeIf { stamped }) }
        return file
    }

    private fun view(state: KwgtWidgetState?, files: List<File>, bound: Boolean = true) =
        JSONObject(Json.write(host.report(bound, state, files))!!)

    @Test fun comparesExactHostLabelWithIndependentlyMatchedArchiveAndRemovesOnlyItsRevision() {
        val file = archive(41)
        val before = file.readBytes()
        val marker = KwgtDraft.archiveTitle(file)
        val result = view(KwgtWidgetState(true, marker), listOf(archive(39), file))
        assertEquals(41, result.getInt("id"))
        assertEquals("cover", result.getString("screen"))
        assertEquals(-2, result.getInt("page"))
        assertEquals("aurora.owl", result.getString("face"))
        assertEquals("Часы и батарея", result.getString("launcherLabel"))
        assertEquals(marker, result.getString("kwgtReportedTitle"))
        assertEquals(presetTitle, result.getString("confirmedPresetTitle"))
        assertEquals(11, result.getInt("archivedPresetFormat"))
        assertEquals(0, result.getInt("archivedFlowCount"))
        assertFalse(result.getBoolean("liveDesignInspected"))
        assertEquals("confirmed_archive", result.getString("titleStatus"))
        assertTrue(result.getBoolean("labelMismatch"))
        val same = host.copy(label = presetTitle).report(true, KwgtWidgetState(true, marker), listOf(file))
        assertFalse(JSONObject(Json.write(same)!!).getBoolean("labelMismatch"))
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun providerOnlyMissingAndAmbiguousArchivesCannotConfirmAnIdentity() {
        val own = archive(41, stamped = false)
        val foreign = archive(42, stamped = false)
        val second = File(folder.root, "41-60c87462-5406-42f3-8db6-fa8ebd14c953.kwgt").also { own.copyTo(it) }
        val state = KwgtWidgetState(true, presetTitle)
        val external = view(state, listOf(foreign))
        assertEquals(presetTitle, external.getString("kwgtReportedTitle"))
        assertEquals("provider_only", external.getString("titleStatus"))
        for (result in listOf(external, view(state, listOf(own, second)), view(state.copy(title="Manual replacement"), listOf(own)),
            view(null, listOf(own)), view(KwgtWidgetState(false, presetTitle), listOf(own)), view(state, listOf(own), bound = false))) {
            assertTrue(result.isNull("confirmedPresetTitle"))
            assertTrue(result.isNull("labelMismatch"))
            assertTrue(result.isNull("archivedPresetFormat"))
            assertTrue(result.isNull("archivedFlowCount"))
        }
        assertTrue(view(state, listOf(own), bound = false).isNull("kwgtReportedTitle"))
    }

    @Test fun inspectorOnlyIssuesAReadForExactIdAndSelectedScope() = runBlocking {
        val calls = mutableListOf<List<String>>()
        fun tools(target: String?) = EtaKwgtTools(target, { cmd, bytes ->
            calls += cmd
            assertNull(bytes)
            Answer.Ok(host.report(false, null, emptyList()))
        }, { error("must not create or seed a draft to inspect") })
        suspend fun inspect(target: String?, args: JSONObject) = tools(target).execute("kwgt_inspect", args)
        val args = JSONObject().put("id",41)
        assertTrue(tools(null).specs.any { it.name == "kwgt_inspect" })
        for (target in listOf(null, "kwgt:41")) assertFalse(inspect(target,args).isError)
        assertEquals(listOf(listOf("inspect","41"), listOf("inspect","41")), calls)
        for (bad in listOf(JSONObject(), JSONObject().put("id",0), JSONObject().put("id",-41),
            JSONObject().put("id","41"), JSONObject().put("id",41.5), JSONObject().put("id",41).put("title","other"))) {
            assertTrue(inspect(null,bad).isError)
        }
        assertTrue(inspect("kwgt:99",args).isError)
        assertTrue(inspect("aurora.owl",args).isError)
        assertEquals(2,calls.size)
    }

    @Test fun editDraftKeepsOriginalHostLabelAndPresetTitleSeparateFromStagedDesignTitle() = runBlocking {
        val token = "27e164b6-56e3-48e1-a096-379fd7cbc192"
        val calls = mutableListOf<String>()
        val tools = EtaKwgtTools("kwgt:41", { args, _ ->
            calls += args.first()
            val json = when (args.first()) {
                "pages" -> """{"screen":"cover","newGridPage":2,"pages":[{"page":-2,"face":"aurora.owl","kwgt":[{"id":41,"title":"Часы и батарея"}]}]}"""
                "edit" -> """{"draftId":"$token","page":-2,"face":"aurora.owl","screen":"cover"}"""
                else -> error("unexpected edit side effect")
            }
            Answer.Ok(Json.parseOrText(json))
        }, {
            EtaKwgtRecipe.build(null, JSONObject("""{"title":"$presetTitle","width":320,"height":120,"layers":[{"type":"clock"}]}"""), emptyMap())
        })
        val begin = JSONObject("""{"request":"draft","screen":"cover","page":-2,"face":"aurora.owl","id":41}""")
        val opened = JSONObject(tools.execute("kwgt_begin", begin).text).getJSONObject("identityAtOpen")
        assertEquals("Часы и батарея", opened.getString("launcherLabel"))
        assertEquals(presetTitle, opened.getString("confirmedPresetTitle"))
        assertTrue(opened.getBoolean("labelMismatch"))
        val staged = tools.execute("kwgt_design", JSONObject().put("draft", token).put("recipe", JSONObject().put("title","New draft title")))
        val summary = JSONObject(staged.text)
        assertEquals("New draft title", summary.getJSONObject("design").getString("title"))
        assertEquals(presetTitle, summary.getJSONObject("identityAtOpen").getString("confirmedPresetTitle"))
        assertEquals(listOf("pages", "edit"), calls)
    }
}
