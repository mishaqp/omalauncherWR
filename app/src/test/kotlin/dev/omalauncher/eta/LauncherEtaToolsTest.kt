package dev.omalauncher.eta

import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LauncherEtaToolsTest {
    private val draft = "27e164b6-56e3-48e1-a096-379fd7cbc192"
    private fun grid() = JSONObject("""{"id":151,"grid":{"columns":2,"rows":1,"x":3,"y":0}}""")
    private fun ok() = Answer.Ok(Obj(mapOf("draftId" to Str(draft))))

    @Test fun gridRelayoutUsesTheConfirmedIdAndNativeEditToken() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val result = etaMoveKwgt(grid(), "kwgt:151") { args ->
            calls += args
            if (args.first() == "edit") ok() else Answer.Ok(null)
        }
        assertFalse(result.isError)
        assertEquals(listOf(listOf("edit", "151"), listOf("layout", draft, "2", "1", "3", "0")), calls)
    }

    @Test fun invalidArgumentsAndMismatchedSelectionCannotStartADraft() = runBlocking {
        val bad = listOf(grid() to "kwgt:152", grid() to "clock.owl", grid().put("id",1.5) to null,
            grid().put("id",0) to null, grid().put("unknown",true) to null,
            grid().put("frame",JSONObject()) to null, grid().apply { getJSONObject("grid").put("x", -1) } to null,
            JSONObject("""{"id":151,"frame":{"width":"100%","height":"1dp","left":"0dp","top":"later"}}""") to null)
        for ((args, target) in bad) {
            assertTrue(etaMoveKwgt(args, target) { error("must not start a draft") }.isError)
        }
    }

    @Test fun freePlacementUsesNativeFaceArgumentsAndStopsOnDeniedOrMalformedDraft() = runBlocking {
        val args = JSONObject("""{"id":151,"frame":{"width":"80%","height":"88dp","left":"center","top":"bottom-16dp"}}""")
        for (invalid in listOf(Answer.Denied("not bound"), Answer.Ok(Obj(mapOf("draftId" to Str("wrong")))))) {
            assertTrue(etaMoveKwgt(args, null) { assertEquals("edit", it.first()); invalid }.isError)
        }
        assertFalse(etaMoveKwgt(args, null) {
            if (it.first() == "edit") ok() else {
                assertEquals(listOf("layout-free",draft,"80%","88dp","center","bottom-16dp"), it)
                Answer.Ok(null)
            }
        }.isError)
    }

    @Test fun cancellingWhileOpeningTheDraftCannotCommitThePlacement() = runBlocking {
        val calls = mutableListOf<String>()
        val job = launch {
            etaMoveKwgt(grid(), null) {
                calls += it.first()
                currentCoroutineContext().cancel()
                ok()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("edit"), calls)
    }

    @Test fun packageNamesCannotCarryFlagsPathsUrlsOrShellSyntax() {
        for (name in listOf("inkscape","g++","lib32-libxml2","python-zope.interface")) {
            val cmd = requireNotNull(etaPackageInstallCommand(name))
            assertTrue(cmd.contains("name='$name'"))
            assertTrue(cmd.contains("for repo in core extra alarm; do"))
            assertTrue(cmd.contains("/usr/bin/pacman -S --needed --noconfirm -- \"\$repo/\$name\""))
            assertTrue(cmd.contains("/usr/bin/pacman -Q -- \"\$name\""))
        }
        for (name in listOf("", " -x", "--config", "aur/yay", "../pkg", "URL://file", "x;id", "pkg\ncmd", "a b", "a'foo")) {
            assertNull(etaPackageInstallCommand(name))
        }
    }
}
