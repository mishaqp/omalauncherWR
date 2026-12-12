package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaToolCategoryTest {
    private fun codex(command: String, cwd: String = "/work") =
        etaCodexToolCategory(JSONObject().put("type", "commandExecution").put("command", command).put("cwd", cwd))

    @Test fun structuredReadsHavePrivateKeysAndDoNotIncludeOutputOrToolIds() {
        val actions = JSONArray()
            .put(JSONObject().put("type", "read").put("path", "/private/file one.kt"))
            .put(JSONObject().put("type", "read").put("path", "/private/second.kt"))
        val item = JSONObject().put("type", "commandExecution").put("id", "first").put("commandActions", actions)
        val result = etaCodexToolCategory(item)
        assertEquals(EtaToolCategory.Read, result.category)
        assertEquals(2, result.readKeys.size)
        assertTrue(result.readKeys.all { it.matches(Regex("[0-9a-f]{64}")) })
        assertFalse(result.toString().contains("private"))
        assertFalse(result.toString().contains(result.readKeys.first()))
        assertEquals(result, etaCodexToolCategory(item.put("id", "second").put("aggregatedOutput", "sensitive")))
    }

    @Test fun shellWrappersAndQuotedPathsRecognizeTheSamePageButKeepDirectoriesAndRangesSeparate() {
        val first = codex("sed -n '1,30p' 'file one.kt'")
        assertEquals(EtaToolCategory.Read, first.category)
        assertEquals(1, first.readKeys.size)
        assertEquals(first, codex("/usr/bin/bash -lc \"sed -n 1,30p '/work/file one.kt'\""))
        assertNotEquals(first, codex("sed -n '31,60p' 'file one.kt'"))
        assertNotEquals(first, codex("sed -n '1,30p' 'file one.kt'", "/other"))
        assertNotEquals(first, codex("cat 'file one.kt'"))
        assertEquals(EtaToolCategory.Docs, codex("cat widgets/docs/home.md").category)
        assertEquals(EtaToolCategory.Write, codex("sed -i s/a/b/ file").category)
        assertEquals(EtaToolCategory.Verify, codex("owl-check 'widget.owl'").category)
        assertEquals(EtaToolCategory.Search, codex("rg title widgets").category)
        assertEquals(EtaToolCategory.ListFiles, codex("rg --files").category)
        assertEquals(EtaToolCategory.Preview, codex("owl-preview file.owl").category)
        assertEquals(EtaToolCategory.Install, codex("pacman -S package").category)
    }

    @Test fun mixedCommandsKeepConfirmedReadsWhileReportingChanges() {
        val actions = JSONArray()
            .put(JSONObject().put("type", "read").put("command", "head -n 40 one two"))
            .put(JSONObject().put("type", "unknown").put("command", "apply_patch"))
        val result = etaCodexToolCategory(JSONObject().put("commandActions", actions), "/work")
        assertEquals(EtaToolCategory.Write, result.category)
        assertEquals(2, result.readKeys.size)
        assertEquals(codex("head -n 40 one").readKeys.first(), result.readKeys.first())
        assertNotEquals(codex("head -n 41 one").readKeys.first(), result.readKeys.first())
    }

    @Test fun qwenKeepsReadOffsetsAndIgnoresUntrustedTitles() {
        val input = JSONObject().put("file_path", "a.txt").put("offset", 0).put("limit", 20)
        val update = JSONObject().put("kind", "read").put("title", "rm file").put("rawInput", input)
        val first = etaQwenToolCategory(update, "/work")
        assertEquals(EtaToolCategory.Read, first.category)
        assertEquals(1, first.readKeys.size)
        input.put("offset", 20)
        assertNotEquals(first, etaQwenToolCategory(update, "/work"))
        assertEquals(EtaToolCategory.Write, etaQwenToolCategory(update.put("kind", "edit")).category)
        assertEquals(EtaToolCategory.Other, etaQwenToolCategory(JSONObject().put("title", "cat path")).category)
        input.put("command", "ls -la")
        assertEquals(EtaToolCategory.ListFiles, etaQwenToolCategory(update.put("kind", "execute")).category)
        val location = JSONObject().put("path", "/work/a.txt").put("line", 1)
        val structured = JSONObject().put("kind", "read").put("locations", JSONArray().put(location))
        val initial = etaQwenToolCategory(structured)
        location.put("line", 21)
        assertNotEquals(initial, etaQwenToolCategory(structured))
    }

    @Test fun apiPagesUseByteOffsetsAndBatchesTrackEachFileWithoutExposingNames() {
        val args = JSONObject().put("path", "a")
        val first = etaApiToolCategory("arch_read_file", args, "/work")
        assertEquals(first, etaApiToolCategory("arch_read_file", args.put("path", "/work/a").put("forceRead", true)))
        assertNotEquals(first, etaApiToolCategory("arch_read_file", args.put("offsetBytes", 64)))
        val batch = JSONObject().put("paths", JSONArray().put("a").put("b"))
        assertEquals(2, etaApiToolCategory("arch_read_files", batch).readKeys.size)
        assertEquals(EtaToolCategory.Docs, etaApiToolCategory("owl_list", JSONObject().put("guide", "nodes")).category)
        assertEquals(EtaToolCategory.Verify, etaApiToolCategory("owl_list", JSONObject().put("verify_file", "a.owl")).category)
        assertEquals(EtaToolCategory.Write, etaApiToolCategory("owl_write").category)
    }

    @Test fun unknownAndCompoundCommandsDoNotInventFileKeys() {
        for (command in listOf("cat a > b", "cat a; rm b", "cat 'unterminated", "cat *.kt", "cat \"\$HOME\"", "cat " + "x".repeat(20_000))) {
            assertEquals(EtaToolClassification(EtaToolCategory.Command), codex(command))
        }
        assertEquals(EtaToolCategory.Search, etaCodexToolCategory(JSONObject().put("type", "webSearch")).category)
        assertEquals(EtaToolCategory.Write, etaCodexToolCategory(JSONObject().put("type", "fileChange")).category)
        assertEquals(EtaToolCategory.Other, etaApiToolCategory("user supplied label").category)
    }
}
