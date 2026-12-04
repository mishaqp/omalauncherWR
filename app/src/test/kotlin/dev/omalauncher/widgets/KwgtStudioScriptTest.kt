package dev.omalauncher.widgets

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KwgtStudioScriptTest {
    @get:Rule val files = TemporaryFolder()

    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
    private val home by lazy {
        files.newFolder("guest").apply {
            File(assets, "kwgt").copyRecursively(resolve(".config/omalauncher/kwgt"))
            resolve("bin").mkdir()
            resolve("bin/omalauncher").apply { writeText(bridge); setExecutable(true) }
            resolve("bin/owl-check").apply { writeText(bridge); setExecutable(true) }
        }
    }
    private val token = "bfad5cc1-545d-403b-a1ec-d39c3493a20c"
    private val face = "kwgt-studio-music.owl"
    private val component = "org.example/org.example.Player"
    private val draft get() = home.resolve(".config/omalauncher/kwgt/drafts/$token")

    private fun run(vararg args: String, expected: Int = 0): String {
        val process = ProcessBuilder(listOf("bash", File(assets, "kwgt-studio.sh").absolutePath) + args)
        process.environment()["HOME"] = home.absolutePath
        process.environment()["PATH"] = home.resolve("bin").absolutePath + ":" + System.getenv("PATH")
        val error = files.newFile()
        process.redirectError(error)
        val running = process.start()
        val out = running.inputStream.bufferedReader().use { it.readText() }
        assertEquals(error.readText() + out, expected, running.waitFor())
        return if (expected == 0) out else error.readText()
    }

    private fun calls() = home.resolve("calls").readLines().map { line ->
        JSONArray(line).let { args -> (0 until args.length()).map { args.getString(it) } }
    }

    private fun jsonValue(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { jsonValue(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { jsonValue(value.get(it)) }
        else -> value
    }

    @Test fun exactInstalledComponentIsTheOnlyAppActionAndPlacementUsesTheVerifiedFace() {
        val title = "Музыка & погода"
        val answer = JSONObject(run("music", title, component))
        assertEquals(11, answer.getInt("id"))
        assertEquals(11, answer.getJSONObject("inspection").getInt("id"))
        val script = home.resolve(".config/omalauncher/widgets/$face").readText()
        assertEquals(File(assets, "kwgt/face-example.owl").readText().replace("  page: 99\n", "  page: -3\n"), script)
        val actual = JSONObject(draft.resolve("preset.json").readText())
        val expected = JSONObject(File(assets, "kwgt/preset-interactive.json").readText())
        expected.getJSONObject("preset_info").put("title", title)
        val root = expected.getJSONObject("preset_root").getJSONArray("viewgroup_items")
        val shortcut = (0 until root.length()).map(root::getJSONObject).single { it.optString("internal_title") == "LauncherShortcut" }
        shortcut.put("config_visible", "ALWAYS")
        val items = shortcut.getJSONArray("viewgroup_items")
        val button = (0 until items.length()).map(items::getJSONObject).single { it.optString("internal_title") == "LauncherButton" }
        button.put("internal_events", JSONArray().put(JSONObject("""{"type":"SINGLE_TAP","action":"LAUNCH_APP","intent":"#Intent;verified-by-phone;end","extra":42}""")))
        assertEquals(jsonValue(expected), jsonValue(actual))
        for (name in listOf("weather", "music", "apps")) {
            assertArrayEquals(File(assets, "kwgt/bitmaps/$name.png").readBytes(), draft.resolve("bitmaps/$name.png").readBytes())
        }
        assertEquals(listOf(
            listOf("pages"), listOf("pages"), listOf("owl-check", home.resolve(".config/omalauncher/widgets/$face").path),
            listOf("begin", face), listOf("apps", token, component),
            listOf("check-free", token, "90%", "236dp", "center", "24%"),
            listOf("apply-free", token, "90%", "236dp", "center", "24%"), listOf("inspect", "11")
        ), calls())
    }

    @Test fun compactViewportRetryUsesFrozenPayloadAndTokenEvenAfterAnAssetUpdate() {
        home.resolve("height").writeText("459")
        home.resolve("timeout").createNewFile()
        assertTrue(run("music", expected = 42).contains("reply timed out"))
        val before = draft.resolve("preset.json").readBytes()
        assertEquals(jsonValue(JSONObject(File(assets, "kwgt/preset-interactive.json").readText())), jsonValue(JSONObject(before.decodeToString())))
        home.resolve(".config/omalauncher/kwgt/preset-interactive.json").writeText("bad update")
        home.resolve("height").writeText("700")
        val answer = JSONObject(run("music"))
        assertEquals(11, answer.getInt("id"))
        assertArrayEquals(before, draft.resolve("preset.json").readBytes())
        run("music")
        assertEquals(1, calls().count { it.first() == "begin" })
        assertEquals(1, calls().count { it.first() == "check-free" })
        assertEquals(List(2) { listOf("apply-free", token, "90%", "48%", "center", "24%") }, calls().filter { it.first() == "apply-free" })
        assertTrue(calls().none { it.first() == "apps" })
    }

    @Test fun failedLayoutCheckDoesNotSubmitAPresetOrReplaceTheFace() {
        val checkBlocked = home.resolve("check-blocked").apply { createNewFile() }
        assertTrue(run("music", expected = 42).contains("overlaps another widget"))
        val faceFile = home.resolve(".config/omalauncher/widgets/$face")
        val original = faceFile.readBytes()
        assertTrue(calls().any { it.first() == "check-free" })
        assertTrue(calls().none { it.first() == "apply-free" })
        assertFalse(home.resolve("installed").exists())
        checkBlocked.delete()
        assertEquals(11, JSONObject(run("music")).getInt("id"))
        assertArrayEquals(original, faceFile.readBytes())
    }

    @Test fun expiredTokenAndDifferentScreenCannotCauseANewPlacement() {
        home.resolve("timeout").createNewFile()
        run("music", expected = 42)
        home.resolve("screen").writeText("cover")
        assertTrue(run("music", expected = 1).contains("another screen"))
        home.resolve("screen").writeText("main")
        home.resolve("expired").createNewFile()
        assertTrue(run("music", expected = 43).contains("draft expired"))
        assertEquals(1, calls().count { it.first() == "begin" })
        assertEquals(2, calls().count { it.first() == "apply-free" && it[1] == token })
    }

    @Test fun foreignFaceAndUnmatchedAppAreNeverReplacedOrGuessed() {
        val occupied = home.resolve(".config/omalauncher/widgets/$face")
        occupied.parentFile.mkdirs()
        occupied.writeText("my own face")
        assertTrue(run("music", expected = 1).contains("already uses"))
        assertEquals("my own face", occupied.readText())
        assertEquals(listOf(listOf("pages")), calls())
        occupied.delete()
        assertTrue(run("music", "Music", "org.example/Guess", expected = 1).contains("no unique installed activity"))
        assertFalse(draft.exists())
        assertFalse(calls().any { it.first() == "apply-free" })
    }

    @Test fun rejectsMisroutedBeginBeforeWritingIntoItsDraftDirectory() {
        home.resolve("misroute").createNewFile()
        assertTrue(run("music", expected = 1).contains("unexpected draft path, face, page, screen or viewport"))
        assertFalse(draft.exists())
        assertFalse(calls().any { it.first() == "apply-free" })
    }

    @Test fun aPageClaimedWhilePreparingNeverPublishesTheFace() {
        home.resolve("page-race").createNewFile()
        assertTrue(run("music", expected = 1).contains("reserved page is no longer available"))
        assertFalse(home.resolve(".config/omalauncher/widgets/$face").exists())
        assertEquals(listOf(listOf("pages"), listOf("pages")), calls())
    }

    @Test fun anUnsubmittedDraftCanBeReopenedOnTheSameFace() {
        val unavailable = home.resolve("app-unavailable")
        unavailable.createNewFile()
        assertTrue(run("music", "Music", component, expected = 1).contains("no unique installed activity"))
        unavailable.delete()
        val result = JSONObject(run("music", "Music", component))
        assertEquals(11, result.getInt("id"))
        assertEquals(2, calls().count { it.first() == "begin" })
        assertEquals(1, calls().count { it.first() == "apply-free" })
    }

    private val bridge = """#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
home = Path(os.environ["HOME"])
args = sys.argv[1:]
if Path(sys.argv[0]).name == "owl-check":
    args = ["owl-check"] + args
else:
    assert args[0] == "kwgt", args
    args = args[1:]
with (home / "calls").open("a") as log:
    print(json.dumps(args), file=log)
def read(name, default):
    path = home / name
    return path.read_text() if path.exists() else default
cmd = args[0]
screen = read("screen", "main")
face = "kwgt-studio-music.owl"
token = "bfad5cc1-545d-403b-a1ec-d39c3493a20c"
size = int(read("height", "460"))
component = "org.example/org.example.Player"
if cmd == "pages":
    loaded = (home / "loaded").exists()
    widgets = [{"id":11}] if (home / "installed").exists() else []
    studioPage = -4 if loaded or ((home / "page-race").exists() and len((home / "calls").read_text().splitlines()) > 1) else -3
    result = {"screen":screen,"newFacePage":-2,"newStudioFacePage":studioPage,"pages":[{"page":-3,"face":face,"kwgt":widgets}] if loaded else []}
elif cmd == "owl-check":
    assert Path(args[1]).is_file()
    (home / "loaded").touch()
    print("OWL OK")
    sys.exit(0)
elif cmd == "begin":
    assert args[1] == face and (home / "loaded").exists()
    result = {"draftId":token,"draftDir":str(home / ".config/omalauncher/kwgt/drafts" / token),"face":face,"page":-3,
              "screen":"cover" if (home / "misroute").exists() else screen,"viewportDp":{"width":380,"height":size}}
elif cmd == "apps":
    assert args[1] == token
    result = [] if (home / "app-unavailable").exists() else [{"component":component,"tap":{"type":"SINGLE_TAP","action":"LAUNCH_APP","intent":"#Intent;verified-by-phone;end","extra":42}}]
elif cmd == "check-free":
    assert args[1] == token and not (home / "installed").exists()
    if (home / "check-blocked").exists():
        print("the free frame overlaps another widget", file=sys.stderr)
        sys.exit(42)
    result = {"operation":"checked","draftId":token,"page":-3,"face":face,"screen":screen,
              "placement":{"operation":"fits","frame":dict(zip(["width","height","left","top"],args[2:]))}}
elif cmd == "apply-free":
    assert args[1] == token
    if (home / "expired").exists():
        print("draft expired", file=sys.stderr)
        sys.exit(43)
    (home / "installed").touch()
    if (home / "timeout").exists():
        (home / "timeout").unlink()
        print("reply timed out", file=sys.stderr)
        sys.exit(42)
    result = {"id":11,"face":face,"page":-3,"screen":screen,"frame":dict(zip(["width","height","left","top"],args[2:]))}
elif cmd == "inspect":
    assert args[1] == "11"
    result = {"id":11,"configured":True}
else:
    raise ValueError(args)
print(json.dumps(result))
"""
}
