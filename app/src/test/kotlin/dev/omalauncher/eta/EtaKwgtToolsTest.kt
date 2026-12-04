package dev.omalauncher.eta

import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.widgets.KwgtDraft
import dev.omalauncher.widgets.lang.Json
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

class EtaKwgtToolsTest {
    @get:Rule val folder = TemporaryFolder()
    private val token = "27e164b6-56e3-48e1-a096-379fd7cbc192"
    private val begin = JSONObject("""{"screen":"main","page":1,"request":"test clock"}""")
    private val recipe = JSONObject("""{"title":"Orbit","width":320,"height":120,"layers":[{"type":"clock"}]}""")
    private val nativeDraft = """{"draftId":"$token","screen":"main","page":1,"draftDir":"/root/path","seedDir":"/tmp/path"}"""
    private val pages = """{"screen":"main","newGridPage":2,"pages":[{"page":1,"kwgt":[{"id":42}]}]}"""
    private fun ok(text: String) = Answer.Ok(Json.parseOrText(text))

    @Test fun resolvesTapStagesDesignAndConfirmsRealNativePlacementOnce() = runBlocking {
        val calls = mutableListOf<List<String>>()
        var received: ByteArray? = null
        var checked: ByteArray? = null
        val tools = EtaKwgtTools(null, { cmd, bytes ->
            calls += cmd
            when (cmd[0]) {
                "pages" -> ok(pages)
                "begin" -> ok(nativeDraft)
                "apps" -> ok("""[{"label":"Clock","component":"clock/.Main","tap":{"type":"SINGLE_TAP","action":"LAUNCH_APP","intent":"installed"}}]""")
                "check" -> { checked = bytes; ok("""{"operation":"checked","kustomImportVerified":false}""") }
                "apply" -> { received = bytes; ok("""{"id":7,"operation":"placed","page":1,"screen":"main"}""") }
                else -> error(cmd)
            }
        }, { error("new widget has no seed") })
        suspend fun run(name: String, args: JSONObject) = tools.execute(name, args).also { assertFalse(it.text, it.isError) }
        val opened = run("kwgt_begin", begin)
        assertFalse(opened.text.contains("/root/"))
        assertFalse(opened.text.contains("seedDir"))
        run("kwgt_begin", begin)
        assertEquals(1, calls.count { it.first() == "begin" })
        val app = run("kwgt_apps", JSONObject().put("draft", token).put("query", "Clock"))
        assertFalse(app.text.contains("installed"))
        run("kwgt_design", JSONObject().put("draft",token).put("recipe",recipe.put("tapApp","clock/.Main")))
        val apply = JSONObject().put("draft", token).put("grid", JSONObject("""{"columns":2,"rows":1,"x":1,"y":0}"""))
        val check = JSONObject(run("kwgt_check", apply).text)
        assertEquals("checked", check.getString("operation"))
        assertFalse(check.getBoolean("kustomImportVerified"))
        assertEquals(listOf("check", token, "2", "1", "1", "0"), calls.last())
        assertTrue(calls.none { it.first() == "apply" })
        assertTrue(run("kwgt_commit", apply).text.contains("placed"))
        assertTrue(run("kwgt_commit", apply).text.contains("alreadyCommitted"))
        assertEquals(1, calls.count { it.first() == "apply" })
        assertEquals(listOf("apply", token, "2", "1", "1", "0"), calls.last())
        assertArrayEquals(received, checked)
        val preset = JSONObject(received!!.toString(Charsets.UTF_8))
        assertEquals("installed", preset.getJSONObject("preset_root").getJSONArray("internal_events").getJSONObject(0).getString("intent"))
        assertTrue(tools.execute("kwgt_commit", apply.put("grid", JSONObject("""{"columns":1,"rows":1}"""))).isError)
    }

    @Test fun refusesStaleTargetsAndForeignTokensBeforeApplying() = runBlocking {
        val calls = mutableListOf<String>()
        val tools = EtaKwgtTools("kwgt:42", { cmd, _ ->
            calls += cmd[0]
            if (cmd[0] == "pages") ok(pages) else error("must not start an edit")
        }, { error("must not read") })
        for (invalid in listOf(begin, JSONObject(begin.toString()).put("id",9),
            JSONObject(begin.toString()).put("id",42).put("screen","cover"), JSONObject(begin.toString()).put("id",42).put("page",2))) {
            assertTrue(tools.execute("kwgt_begin", invalid).isError)
        }
        assertTrue(tools.execute("kwgt_commit", JSONObject().put("draft",token)).isError)
        assertTrue(calls.all { it == "pages" })
    }

    @Test fun nativeEditRetainsOriginalIdAndReportsDenialBeforeRetry() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val native = EtaKwgtTools("kwgt:42", { cmd, _ ->
            calls += cmd
            when (cmd[0]) {
                "pages" -> ok(pages)
                "edit" -> ok(nativeDraft)
                "check" -> ok("""{"operation":"checked","placement":{"id":42,"operation":"unchanged"}}""")
                "apply" -> if (calls.count { it.first()=="apply" } == 1) Answer.Denied("Android needs consent") else ok("""{"id":42,"operation":"updated"}""")
                else -> error(cmd)
            }
        }, { EtaKwgtRecipe.build(null, recipe, emptyMap()) })
        assertFalse(native.execute("kwgt_begin", begin.put("id",42)).isError)
        val edit = JSONObject().put("draft",token).put("recipe",JSONObject().put("title","New name"))
        assertFalse(native.execute("kwgt_design", edit).isError)
        assertTrue(native.execute("kwgt_commit", JSONObject().put("draft",token).put("grid",JSONObject())).isError)
        val apply = JSONObject().put("draft",token)
        assertFalse(native.execute("kwgt_check", apply).isError)
        assertTrue(native.execute("kwgt_check", JSONObject().put("draft",token).put("grid",JSONObject())).isError)
        assertTrue(native.execute("kwgt_commit", apply).isError)
        assertFalse(native.execute("kwgt_commit", apply).isError)
        assertEquals(listOf(listOf("pages"),listOf("edit","42"),listOf("check",token),listOf("apply",token),listOf("apply",token)), calls)
    }

    @Test fun nativeArchivePreservesBundledAssetsAndValidatesReplacement() {
        val original = folder.newFolder()
        val seed = EtaKwgtRecipe.build(null, recipe, emptyMap())
        File(original,"preset.json").writeText(seed.toString())
        val texture = File(original,"bitmaps/cloud.png").apply { parentFile!!.mkdir(); writeBytes(byteArrayOf(1,2,3)) }
        val archive = File(folder.root,"42-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        archive.outputStream().use { KwgtDraft.pack(original.parentFile!!, original.toPath().fileName, it, archive.name) }
        val updated = EtaKwgtRecipe.build(KwgtDraft.designFromArchive(archive), JSONObject().put("title","Sunrise"), emptyMap())
        val next = File(folder.root,"42-60c87462-5406-42f3-8db6-fa8ebd14c953.kwgt")
        next.outputStream().use { KwgtDraft.packNative(archive, updated.toString().toByteArray(), it, next.name) }
        ZipFile(next).use { zip -> assertArrayEquals(texture.readBytes(), zip.getInputStream(zip.getEntry("bitmaps/cloud.png")).use { it.readBytes() }) }
        assertEquals("Sunrise", KwgtDraft.designFromArchive(next).getJSONObject("preset_info").getString("title"))
        assertThrows(IllegalArgumentException::class.java) { KwgtDraft.packNative(null, ByteArray(256 * 1024 + 1), ByteArrayOutputStream(), null) }
        assertThrows(java.io.IOException::class.java) { KwgtDraft.packNative(null, "{}".toByteArray(), ByteArrayOutputStream(), null) }
    }
}
