package dev.omalauncher.eta

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaWorkspaceTest {
    private fun arch(home: File, selected: () -> String? = { null }, running: Boolean = true) = EtaArchTools(
        { running },
        { script -> ProcessBuilder("/bin/sh", "-c", script).directory(home).start() },
        { it.destroyForcibly() },
        workspace = selected,
    )

    @Test fun presetsMatchTheLauncherGuestAndPathsRemainLiteral() {
        assertEquals("/root", EtaWorkspace.HOME)
        assertEquals("/root/.config/omalauncher/widgets", EtaWorkspace.WIDGETS)
        assertEquals("/root/.config/omalauncher/style", EtaWorkspace.STYLE)
        for (path in listOf("/", "/project with a space", "/a/'.git", "/root/документы")) {
            assertTrue(path, EtaWorkspace.valid(path))
        }
        for (path in listOf("", "relative", "~", "content://picker/path", "/bad\u0000dir", "/a\nb", "/\ud800", "/" + "я".repeat(512))) {
            assertFalse(path, EtaWorkspace.valid(path))
        }
    }

    @Test fun customPathIsProbedAsAnActualDirectoryInTheGuest() = runBlocking {
        val temp = Files.createTempDirectory("eta-workspace").toFile()
        try {
            val selected = File(temp, "selected ' \$(touch injected)").also { assertTrue(it.mkdir()) }
            val text = File(temp, "document").also { it.writeText("a") }
            val client = arch(temp)
            assertEquals(EtaWorkspaceCheck.Ready, client.checkWorkspace(selected.path))
            assertEquals(EtaWorkspaceCheck.Missing, client.checkWorkspace(text.path))
            assertEquals(EtaWorkspaceCheck.Missing, client.checkWorkspace(File(temp, "deleted").path))
            assertFalse(File(temp, "injected").exists())
            assertEquals(EtaWorkspaceCheck.Invalid, client.checkWorkspace("./relative"))
            assertEquals(EtaWorkspaceCheck.Unavailable, arch(temp, running = false).checkWorkspace(selected.path))
        } finally { temp.deleteRecursively() }
    }

    @Test fun shellReadWriteAndSearchUseSelectionAndExplicitOverride() = runBlocking {
        val home = Files.createTempDirectory("eta-workspace").toFile()
        try {
            val folder = File(home, "one ' selected").also { assertTrue(it.mkdir()) }
            val sub = File(folder, "sub").also { assertTrue(it.mkdir()) }
            val marker = "selected-document"
            val client = arch(home, { folder.path })
            suspend fun output(tool: String, args: JSONObject): String {
                val result = client.execute(tool, args)
                assertFalse(result.text, result.isError)
                return JSONObject(result.text).getString("stdout")
            }
            val shell = JSONObject().put("command", "pwd")
            assertEquals(folder.canonicalPath, output("arch_run", shell).trim())
            assertEquals(sub.canonicalPath, output("arch_run", JSONObject(shell.toString()).put("cwd", "sub")).trim())
            assertEquals(home.canonicalPath, output("arch_run", JSONObject(shell.toString()).put("cwd", home.path)).trim())
            output("arch_write_file", JSONObject().put("path", "doc.txt").put("text", marker))
            assertFalse(File(home, "doc.txt").exists())
            assertEquals(marker, output("arch_read_file", JSONObject().put("path", "doc.txt")))
            assertTrue(output("arch_search_files", JSONObject().put("query", marker)).contains("doc.txt:1:"))
            assertEquals(marker, File(folder, "doc.txt").readText())
        } finally { home.deleteRecursively() }
    }

    @Test fun missingSelectionFailsClosedForRelativeWorkAndNoSelectionKeepsOriginalGuestCwd() = runBlocking {
        val home = Files.createTempDirectory("eta-workspace").toFile()
        try {
            val base = arch(home)
            val shell = JSONObject().put("command", "pwd")
            assertEquals(home.canonicalPath, JSONObject(base.execute("arch_run", shell).text).getString("stdout").trim())
            assertTrue(base.execute("arch_search_files", JSONObject().put("query", "test")).isError)
            val missing = arch(home, { File(home, "gone").path })
            assertTrue(missing.execute("arch_write_file", JSONObject().put("path", "new").put("text", "lost")).isError)
            assertFalse(File(home, "new").exists())
            val absolute = File(home, "outside").also { it.writeText("absolute") }
            val result = missing.execute("arch_read_file", JSONObject().put("path", absolute.path))
            assertFalse(result.text, result.isError)
            assertEquals("absolute", JSONObject(result.text).getString("stdout"))
        } finally { home.deleteRecursively() }
    }
}
