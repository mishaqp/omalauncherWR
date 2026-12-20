package dev.omalauncher.eta

import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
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

    @Test fun archHonorsExplicitTimeoutsLongerThanTwoMinutes() = runBlocking {
        val arch = tools()
        val spec = arch.specs.single { it.name == "arch_run" }
        val timeout = spec.parameters.getJSONObject("properties").getJSONObject("timeoutSeconds")
        assertFalse(timeout.has("maximum"))
        val result = arch.execute("arch_run", JSONObject().put("command", "printf ready").put("timeoutSeconds", 3600))
        assertFalse(result.text, result.isError)
        assertEquals("ready", JSONObject(result.text).getString("stdout"))
    }

    @Test fun timeoutAndCancellationStopOnlyTheStartedProcess() = runBlocking {
        val sibling = ProcessBuilder("sleep", "20").start()
        try {
            val timed = tools().execute("arch_run", JSONObject().put("command", "exec sleep 20").put("timeoutSeconds", 1))
            assertTrue(timed.isError)
            assertTrue(timed.outcomeUnknown)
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
            assertTrue(JSONObject(created.text).optBoolean("verified"))
            assertEquals(dev.omalauncher.widgets.lang.sha256Hex(content.toByteArray()), JSONObject(created.text).getString("sha256"))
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

    private fun batch(vararg names: String) = JSONObject().put("paths", JSONArray(names.toList()))

    @Test fun groupedReadsUseOneGuestAndReportEachFileInOrder() = runBlocking {
        val dir = Files.createTempDirectory("eta-project").toFile()
        try {
            var starts = 0
            val arch = tools { starts++ }
            val file = dir.resolve("a' \$(touch injected)")
            val content = "line\nnot_regular\n0 - \n'."
            file.writeText(content)
            dir.resolve("empty").writeText("")
            dir.resolve("large").writeBytes(ByteArray(1024 * 1024 + 1))
            Files.createSymbolicLink(dir.resolve("link").toPath(), file.toPath())
            val result = arch.execute("arch_read_files",
                batch("missing", file.name, "link", "large", "empty").put("cwd", dir.path))
            assertEquals(1, starts)
            assertTrue(result.isError)
            assertFalse(dir.resolve("injected").exists())
            val rows = JSONObject(result.text).getJSONArray("files")
            assertEquals(5, rows.length())
            for (index in listOf(0, 2, 3)) {
                assertFalse(rows.getJSONObject(index).getBoolean("ok"))
                assertFalse(rows.getJSONObject(index).has("stdout"))
            }
            assertEquals(file.name, rows.getJSONObject(1).getString("path"))
            assertEquals(content, rows.getJSONObject(1).getString("stdout"))
            assertEquals("", rows.getJSONObject(4).getString("stdout"))
            val update = JSONObject().put("path", file.path).put("text", "updated")
                .put("base_sha256", rows.getJSONObject(1).getString("sha256"))
            assertFalse(arch.execute("arch_write_file", update).isError)
            assertEquals("updated", file.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun groupedPagesKeepUtf8OffsetsAndShareReadReceiptsWithSingleFileCalls() = runBlocking {
        val dir = Files.createTempDirectory("eta-project").toFile()
        try {
            val text = "波".repeat(2200)
            dir.resolve("long").writeText(text)
            val short = dir.resolve("short")
            short.writeText("a".repeat(2048))
            val arch = EtaArchTools({ true }, { ProcessBuilder("/bin/sh", "-c", it).start() },
                { it.destroyForcibly() }, workspace = { dir.path })
            val args = batch("long", "short")
            suspend fun read() = JSONObject(arch.execute("arch_read_files", args).text).getJSONArray("files")
            val first = read().getJSONObject(0)
            val offset = first.getInt("nextOffsetBytes")
            assertEquals(offset, first.getString("stdout").toByteArray().size)
            val rest = arch.execute("arch_read_file", JSONObject().put("path", "long").put("offsetBytes", offset))
            assertEquals(text, first.getString("stdout") + JSONObject(rest.text).getString("stdout"))
            assertEquals(first.getString("sha256"), JSONObject(rest.text).getString("sha256"))
            val single = arch.execute("arch_read_file", JSONObject().put("path", "short"))
            assertTrue(JSONObject(single.text).getBoolean("unchanged"))
            assertTrue(read().getJSONObject(0).getBoolean("unchanged"))
            short.writeText("b".repeat(2048))
            assertEquals(short.readText(), read().getJSONObject(1).getString("stdout"))
            args.put("forceRead", true)
            assertEquals(short.readText(), read().getJSONObject(1).getString("stdout"))
            args.remove("forceRead")
            arch.beginRequest()
            assertEquals(short.readText(), read().getJSONObject(1).getString("stdout"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun groupedReadsRejectUnsafeOrOversizedRequestsBeforeLaunching() = runBlocking {
        val invalid = tools { fail("Unexpected launch") }
        val cases = listOf(batch(), batch("one"), batch("a", "a"), batch("a", "b", "c", "d", "e", "f", "g"),
            batch("a", "b\nx"), batch("a", "я".repeat(513)), batch("a", "\ud800"), batch("a", ""),
            batch("a", "b").put("command", "true"), batch("a", "b").put("forceRead", 1),
            JSONObject().put("paths", JSONArray().put("a").put(1)))
        for (request in cases) assertTrue(invalid.execute("arch_read_files", request).isError)
        assertTrue(tools(false) { fail("Unexpected launch") }.execute("arch_read_files", batch("a", "b")).isError)
    }

    @Test fun aBrokenBatchDoesNotMarkUnreturnedPagesAsSeen() = runBlocking {
        val dir = Files.createTempDirectory("eta-project").toFile()
        try {
            val text = "a".repeat(1500)
            dir.resolve("page").writeText(text)
            val payload = java.util.Base64.getEncoder().encodeToString(text.toByteArray())
            var first = true
            val arch = EtaArchTools({ true }, { script ->
                val command = if (first) "printf '1500 - $payload\\ninvalid\\n'" else script
                first = false
                ProcessBuilder("/bin/sh", "-c", command).directory(dir).start()
            }, { it.destroyForcibly() })
            assertTrue(arch.execute("arch_read_files", batch("page", "other")).isError)
            val next = arch.execute("arch_read_file", JSONObject().put("path", "page"))
            assertEquals(text, JSONObject(next.text).getString("stdout"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun groupedReadsRejectFilesReplacedDuringHashingAndFailedEmptyReads() = runBlocking {
        val dir = Files.createTempDirectory("eta-race").toFile()
        try {
            dir.resolve("before").writeText("a".repeat(9000))
            dir.resolve("replacement").writeText("b".repeat(9000))
            dir.resolve("empty").writeText("")
            dir.resolve("ok").writeText("remaining")
            fun binary(name: String, script: String) {
                val file = dir.resolve(name)
                file.writeText("#!/bin/sh\n$script\n")
                assertTrue(file.setExecutable(true))
            }
            binary("sha256sum", "/usr/bin/sha256sum || exit 1\nmv replacement before")
            binary("head", "[ -s /dev/stdin ] || exit 1\nexec /usr/bin/head \"\$@\"")
            val arch = EtaArchTools({ true }, { script ->
                ProcessBuilder("/bin/sh", "-c", script).directory(dir).apply {
                    environment()["PATH"] = dir.path + ":" + environment()["PATH"]
                }.start()
            }, { it.destroyForcibly() })
            val result = arch.execute("arch_read_files", batch("before", "empty", "ok"))
            assertTrue(result.isError)
            val rows = JSONObject(result.text).getJSONArray("files")
            for (index in 0..1) {
                val row = rows.getJSONObject(index)
                assertFalse(row.getBoolean("ok"))
                assertFalse(row.has("sha256"))
                assertFalse(row.has("stdout"))
            }
            assertEquals("remaining", rows.getJSONObject(2).getString("stdout"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun groupedReadsRejectMalformedUtf8IncludingAcrossThePageBoundary() = runBlocking {
        val dir = Files.createTempDirectory("eta-utf8").toFile()
        try {
            dir.resolve("malformed").writeBytes(byteArrayOf(0xc3.toByte(), 0x28))
            dir.resolve("partial").writeBytes(byteArrayOf(0xe2.toByte()))
            dir.resolve("split").writeBytes(ByteArray(2047) + byteArrayOf(0xe2.toByte(), 0x28))
            dir.resolve("valid").writeText("x".repeat(2047) + "🙂")
            val result = tools().execute("arch_read_files", batch("malformed", "partial", "split", "valid").put("cwd", dir.path))
            assertTrue(result.isError)
            val rows = JSONObject(result.text).getJSONArray("files")
            for (index in 0..2) assertFalse(rows.getJSONObject(index).getBoolean("ok"))
            assertEquals(2047, rows.getJSONObject(3).getInt("nextOffsetBytes"))
            assertEquals("x".repeat(2047), rows.getJSONObject(3).getString("stdout"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun groupedOutputBudgetIncludesAllFilesAndAlwaysFitsTheToolTransport() = runBlocking {
        val dir = Files.createTempDirectory("eta-budget").toFile()
        try {
            val paths = (1..6).map { dir.resolve("file$it").apply { writeBytes(ByteArray(10_000)) }.path }
            val result = tools().execute("arch_read_files", batch(*paths.toTypedArray()))
            assertFalse(result.isError)
            assertTrue(result.text.length <= 64 * 1024)
            val files = JSONObject(result.text).getJSONArray("files")
            assertEquals(6, files.length())
            var bytes = 0
            for (i in paths.indices) {
                val entry = files.getJSONObject(i)
                assertTrue(entry.getBoolean("stdoutTruncated"))
                bytes += entry.getInt("stdoutBytes")
            }
            assertTrue(bytes in 1..8192)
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
