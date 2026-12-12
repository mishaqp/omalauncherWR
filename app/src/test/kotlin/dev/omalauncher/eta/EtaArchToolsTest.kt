package dev.omalauncher.eta

import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaArchToolsTest {
    private fun tools(running: Boolean = true, started: (Process) -> Unit = {}) = EtaArchTools(
        { running },
        { script -> ProcessBuilder("/bin/sh", "-c", script).start().also(started) },
        { it.destroyForcibly() },
    )

    @Test fun shellReturnsExitStreamsAndUsesLiteralWorkingDirectory() = runBlocking {
        val dir = Files.createTempDirectory("eta cwd '").toFile()
        try {
            val result = tools().execute("arch_run", JSONObject().put("cwd", dir.path)
                .put("command", "pwd; printf problem >&2; exit 23"))
            assertTrue(result.isError)
            val json = JSONObject(result.text)
            assertEquals(23, json.getInt("exitCode"))
            assertEquals(dir.canonicalPath, json.getString("stdout").trim())
            assertEquals("problem", json.getString("stderr"))
            assertFalse(json.getBoolean("timedOut"))
        } finally { dir.delete() }
    }

    @Test fun timeoutAndCancellationStopOnlyTheStartedProcess() = runBlocking {
        val sibling = ProcessBuilder("sleep", "20").start()
        try {
            val timed = tools().execute("arch_run", JSONObject().put("command", "exec sleep 20").put("timeoutSeconds", 1))
            assertTrue(timed.isError)
            assertTrue(JSONObject(timed.text).getBoolean("timedOut"))
            assertTrue(JSONObject(timed.text).isNull("exitCode"))
            val started = CompletableDeferred<Process>()
            val arch = tools { started.complete(it) }
            val job = launch { arch.execute("arch_run", JSONObject().put("command", "exec sleep 20")) }
            val process = withTimeout(3_000) { started.await() }
            job.cancelAndJoin()
            assertTrue(process.waitFor(2, TimeUnit.SECONDS))
            assertTrue(sibling.isAlive)
        } finally { sibling.destroyForcibly() }
    }

    @Test fun boundsOutputAndNeverStartsForStoppedGuestOrInvalidArguments() = runBlocking {
        val stopped = tools(false) { fail("Unexpected launch") }
        val invalid = tools { fail("Unexpected launch") }
        assertTrue(stopped.execute("arch_run", JSONObject().put("command", "true")).isError)
        assertTrue(invalid.execute("arch_run", JSONObject().put("command", "true").put("timeoutSeconds", 0)).isError)
        assertTrue(invalid.execute("arch_run", JSONObject().put("command", "true").put("cwd", "-P")).isError)
        val large = tools().execute("arch_run", JSONObject().put("command", "head -c 102400 /dev/zero | tr '\\000' 'x'"))
        assertFalse(large.text, large.isError)
        val json = JSONObject(large.text)
        assertTrue(json.getBoolean("stdoutTruncated"))
        assertTrue(json.getString("stdout").length in 1 until 102400)
    }

    @Test fun projectFileCanBeCreatedReadSearchedAndEditedWithItsDigest() = runBlocking {
        val dir = Files.createTempDirectory("eta-project").toFile()
        try {
            val arch = tools()
            val name = "a' file.txt"
            fun file() = JSONObject().put("cwd", dir.path).put("path", name)
            val content = "hello\nworld '\$HOME'\n"
            val created = arch.execute("arch_write_file", file().put("text", content))
            assertFalse(created.text, created.isError)
            val read = arch.execute("arch_read_file", file())
            assertFalse(read.text, read.isError)
            val json = JSONObject(read.text)
            assertEquals(content, json.getString("stdout"))
            assertTrue(json.getString("sha256").matches(Regex("[0-9a-f]{64}")))
            assertTrue(arch.execute("arch_write_file", file().put("text", "overwrite")).isError)
            java.io.File(dir, ".env").writeText("hello PRIVATE")
            val search = arch.execute("arch_search_files", JSONObject().put("cwd", dir.path).put("query", "hello"))
            assertTrue(search.text, JSONObject(search.text).getString("stdout").contains(name))
            assertFalse(search.text.contains("PRIVATE"))
            val saved = arch.execute("arch_write_file", file().put("base_sha256", json.getString("sha256")).put("text", "updated"))
            assertFalse(saved.text, saved.isError)
            assertTrue(arch.execute("arch_write_file", file().put("base_sha256", json.getString("sha256")).put("text", "stale")).isError)
            assertEquals("updated", java.io.File(dir, name).readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun toolResultsFitTheChatTransportAndFilePagesPreserveMultibyteText() = runBlocking {
        val dir = Files.createTempDirectory("eta-paging").toFile()
        try {
            val arch = tools()
            val both = arch.execute("arch_run", JSONObject().put("command",
                "head -c 100000 /dev/zero; head -c 100000 /dev/zero >&2"))
            assertTrue(both.text.length <= 64 * 1024)
            val content = "波".repeat(9000)
            java.io.File(dir, "text.txt").writeText(content)
            val rebuilt = StringBuilder()
            var next = 0
            do {
                val result = arch.execute("arch_read_file", JSONObject().put("cwd", dir.path)
                    .put("path", "text.txt").put("offsetBytes", next))
                assertFalse(result.text, result.isError)
                val page = JSONObject(result.text)
                rebuilt.append(page.getString("stdout"))
                next = page.optInt("nextOffsetBytes", -1)
            } while (next >= 0)
            assertEquals(content, rebuilt.toString())
        } finally { dir.deleteRecursively() }
    }

    @Test fun unchangedPagesKeepTheirDigestAndOffsetButDoNotRepeatContentAcrossToolCalls() = runBlocking {
        val dir = Files.createTempDirectory("eta-cache").toFile()
        try {
            val file = dir.resolve("page")
            val text = "波".repeat(6500)
            file.writeText(text)
            val arch = tools()
            arch.beginRequest()
            val args = JSONObject().put("cwd", dir.path).put("path", file.name)
            suspend fun read() = JSONObject(arch.execute("arch_read_file", args).text)
            val first = read()
            val next = first.getInt("nextOffsetBytes")
            val repeat = read()
            assertTrue(repeat.getBoolean("unchanged"))
            assertFalse(repeat.has("stdout"))
            assertEquals(first.getString("sha256"), repeat.getString("sha256"))
            assertEquals(next, repeat.getInt("nextOffsetBytes"))
            args.put("offsetBytes", next)
            assertEquals(first.getString("stdout"), read().getString("stdout"))
            assertEquals(next, read().getInt("offsetBytes"))
            args.put("offsetBytes", 0).put("forceRead", true)
            assertEquals(first.getString("stdout"), read().getString("stdout"))
            args.remove("forceRead")
            arch.beginRequest()
            assertEquals(first.getString("stdout"), read().getString("stdout"))
            val timestamp = file.lastModified()
            file.writeText(text.dropLast(1) + "雨")
            file.setLastModified(timestamp)
            val updated = read()
            assertEquals(first.getString("stdout"), updated.getString("stdout"))
            assertNotEquals(first.getString("sha256"), updated.getString("sha256"))
            assertTrue(file.delete())
            assertTrue(arch.execute("arch_read_file", args).isError)
        } finally { dir.deleteRecursively() }
    }

    @Test fun identicalRelativePathsInDifferentFoldersNeverShareReadReceipts() = runBlocking {
        val dir = Files.createTempDirectory("eta-folders").toFile()
        try {
            val arch = tools()
            arch.beginRequest()
            for (name in listOf("one", "two")) {
                val cwd = dir.resolve(name).also { it.mkdir() }
                val content = "x".repeat(2048)
                cwd.resolve("page").writeText(content)
                val args = JSONObject().put("cwd", cwd.path).put("path", "page")
                val read = arch.execute("arch_read_file", args)
                assertEquals(content, JSONObject(read.text).getString("stdout"))
                assertTrue(JSONObject(arch.execute("arch_read_file", args).text).getBoolean("unchanged"))
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun simultaneousWritesWithTheSameBaseCannotBothReplaceTheFile() = runBlocking {
        val dir = Files.createTempDirectory("eta-race").toFile()
        try {
            val bin = java.io.File(dir, "bin").also { it.mkdir() }
            val chmod = java.io.File(bin, "chmod")
            chmod.writeText("#!/bin/sh\nsleep 0.3\nexec /bin/chmod \"$@\"\n")
            check(chmod.setExecutable(true))
            fun client() = EtaArchTools({ true }, { script ->
                ProcessBuilder("/bin/sh", "-c", script).apply {
                    environment()["PATH"] = bin.path + ":" + environment()["PATH"]
                }.start()
            }, { it.destroyForcibly() })
            val args = JSONObject().put("cwd", dir.path).put("path", "state.txt")
            java.io.File(dir, "state.txt").writeText("before")
            val digest = JSONObject(client().execute("arch_read_file", args).text).getString("sha256")
            val writes = listOf("first", "second").map { new ->
                async { client().execute("arch_write_file", JSONObject(args.toString()).put("base_sha256", digest).put("text", new)) }
            }
            assertEquals(1, writes.map { it.await() }.count { !it.isError })
        } finally { dir.deleteRecursively() }
    }
}
