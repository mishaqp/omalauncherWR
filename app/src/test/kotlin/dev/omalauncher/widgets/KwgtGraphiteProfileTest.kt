package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class KwgtGraphiteProfileTest {
    @get:Rule val files = TemporaryFolder()
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
    private val examples = assets.resolve("kwgt")
    private val preset = examples.resolve("preset-graphite.json")
    private val face = "kwgt-studio-daily.owl"
    private val token = "41276b1b-05d4-48b2-b6d6-503caad5d5ba"

    @Test fun presetKeepsLiveDataClockAndIndependentActionsEditable() {
        val source = examples.resolve("face-graphite.owl").readText()
        val program = Compiler.compile(source.replace("  page: 99\n", "  page: -4\n"))
        assertEquals(OwlKind.Face, program.kind)
        assertEquals(-4, program.page)
        assertTrue(source.contains("source apps = android.apps"))
        assertTrue(source.contains("androidApp(target.key)"))
        assertTrue(source.contains("else { launcher(\"drawer\") }"))

        val json = JSONObject(preset.readText())
        val root = json.getJSONObject("preset_root")
        val layers = root.layers()
        assertFalse(root.has("internal_events"))
        assertEquals(setOf("CLOCK_HOUR_SMOOTH", "CLOCK_MINUTE"), layers.map { it.optString("config_rotate_mode") }.filter(String::isNotEmpty).toSet())
        val expressions = layers.map { it.optString("text_expression") }
        assertTrue(expressions.any { it.contains("wi(temp)") })
        assertTrue(expressions.any { it.contains("bi(level)") && it.contains("bi(temp)") })
        for (day in 1..5) {
            assertTrue(expressions.any { it.contains("wf(max,$day)") })
            assertTrue(expressions.any { it.contains("wf(min,$day)") })
        }
        val actions = layers.mapNotNull { it.optJSONArray("internal_events") }.map { events ->
            assertEquals(1, events.length())
            events.getJSONObject(0)
        }
        assertEquals(setOf("SWITCH_GLOBAL", "KUSTOM_ACTION"), actions.map { it.getString("action") }.toSet())
        assertTrue(actions.all { it.getString("type") == "SINGLE_TAP" && !it.has("intent") })
        assertEquals("SWITCH", root.getJSONObject("globals_list").getJSONObject("detail").getString("type"))
        val draft = files.newFolder("draft")
        preset.copyTo(draft.resolve("preset.json"))
        val archive = files.newFile("1-41276b1b-05d4-48b2-b6d6-503caad5d5ba.kwgt")
        archive.outputStream().use { KwgtDraft.pack(files.root, draft.toPath().fileName, it) }
        ZipFile(archive).use { zip ->
            val payload = zip.getInputStream(zip.getEntry("preset.json")).use { it.readBytes() }
            assertArrayEquals(preset.readBytes(), payload)
        }
    }

    @Test fun graphiteRetriesTheSameFaceDraftPayloadAndFrame() {
        val home = files.newFolder("guest")
        examples.copyRecursively(home.resolve(".config/omalauncher/kwgt"))
        val bin = home.resolve("bin").apply { mkdir() }
        for (program in listOf("omalauncher", "owl-check")) {
            bin.resolve(program).apply { writeText(bridge); setExecutable(true) }
        }
        home.resolve("timeout").createNewFile()
        val existing = home.resolve(".config/omalauncher/widgets/existing.owl")
        requireNotNull(existing.parentFile).mkdirs()
        existing.writeText("existing face")
        val draft = home.resolve(".config/omalauncher/kwgt/drafts/$token/preset.json")

        fun run(vararg args: String, expected: Int = 0): String {
            val builder = ProcessBuilder(listOf("bash", assets.resolve("kwgt-studio.sh").absolutePath) + args)
            builder.environment()["HOME"] = home.absolutePath
            builder.environment()["PATH"] = bin.absolutePath + ":" + System.getenv("PATH")
            val errors = files.newFile()
            builder.redirectError(errors)
            val process = builder.start()
            val out = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(errors.readText() + out, expected, process.waitFor())
            return if (expected == 0) out else errors.readText()
        }

        assertTrue(run("--profile", "graphite", "daily", "Graphite test", expected = 42).contains("original draft"))
        val before = draft.readBytes()
        val installed = JSONObject(run("--profile", "graphite", "daily", "Graphite test"))
        assertEquals(11, installed.getInt("id"))
        assertEquals(11, installed.getJSONObject("inspection").getInt("id"))
        assertEquals(face, installed.getString("face"))
        assertEquals("Graphite test", JSONObject(draft.readText()).getJSONObject("preset_info").getString("title"))
        assertArrayEquals(before, draft.readBytes())
        assertTrue(run("daily", "Graphite test", expected = 1).contains("another screen or request"))
        assertEquals(11, JSONObject(run("--profile", "graphite", "daily", "Graphite test")).getInt("id"))
        val calls = home.resolve("calls").readLines()
        assertEquals(1, calls.count { it.startsWith("begin ") })
        assertEquals(listOf("check-free $token 90% 46% center 7%"), calls.filter { it.startsWith("check-free ") })
        assertEquals(List(2) { "apply-free $token 90% 46% center 7%" }, calls.filter { it.startsWith("apply-free ") })
        assertTrue(calls.none { it.startsWith("apps ") })
        assertEquals("existing face", existing.readText())
    }

    private fun JSONObject.layers(): List<JSONObject> {
        val children = optJSONArray("viewgroup_items")
        return listOf(this) + if (children == null) emptyList() else (0 until children.length()).flatMap { children.getJSONObject(it).layers() }
    }

    private val bridge = """#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
home = Path(os.environ["HOME"])
args = sys.argv[1:]
if Path(sys.argv[0]).name == "owl-check":
    assert Path(args[0]).is_file()
    sys.exit(0)
assert args[0] == "kwgt", args
args = args[1:]
with (home / "calls").open("a") as log:
    print(" ".join(args), file=log)
face = "kwgt-studio-daily.owl"
draft = home / ".config/omalauncher/kwgt/drafts" / "41276b1b-05d4-48b2-b6d6-503caad5d5ba"
found = (home / ".config/omalauncher/widgets" / face).exists()
installed = (home / "installed").exists()
page = {"screen":"main","page":-4,"face":face}
if args[0] == "pages":
    result = {"screen":"main", "newStudioFacePage":-5 if found else -4,
              "pages": [{"face":"existing.owl","page":1,"kwgt":[]}]+[{**page,"kwgt":[{"id":11}] if installed else []}] if found
              else [{"face":"existing.owl","page":1,"kwgt":[]}]}
elif args[0] == "begin":
    assert args[1] == face and found
    result = {**page,"draftId":draft.name,"draftDir":str(draft),"viewportDp":{"width":380,"height":700}}
elif args[0] == "check-free":
    assert args[1] == draft.name and (draft / "preset.json").exists() and not installed
    result = {**page,"operation":"checked","draftId":draft.name,
              "placement":{"operation":"fits","frame":dict(zip(["width","height","left","top"],args[2:]))}}
elif args[0] == "apply-free":
    assert args[1] == draft.name and (draft / "preset.json").exists()
    (home / "installed").touch()
    if (home / "timeout").exists():
        (home / "timeout").unlink()
        sys.exit(42)
    result = {**page,"id":11,"frame":dict(zip(["width","height","left","top"],args[2:]))}
elif args[0] == "inspect":
    assert args[1] == "11" and installed
    result = {"id":11,"configured":True}
else:
    raise ValueError(args)
print(json.dumps(result))
"""
}
