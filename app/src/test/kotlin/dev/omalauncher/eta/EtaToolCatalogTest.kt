package dev.omalauncher.eta

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaToolCatalogTest {
    private val tools = listOf("launcher_state", "arch_run", "arch_read_file", "owl_list", "owl_write", "android_screen_read", "android_open_app")
        .map { EtaToolSpec(it, it, JSONObject()) }

    @Test fun lazyGroupsArePerRequestAndNeverInventTools() {
        val a = EtaToolCatalog(tools, "привет", false)
        val b = EtaToolCatalog(tools, "привет", false)
        assertEquals(listOf("launcher_state", "android_open_app", ETA_LOAD_TOOLS), a.specs.map { it.name })
        assertTrue(a.load(JSONObject("""{"groups":["arch","root"]}""")).isError)
        assertTrue(a.load(JSONObject("""{"groups":["owl"],"execute":"now"}""")).isError)
        assertEquals(b.specs.map { it.name }, a.specs.map { it.name })
        assertFalse(a.load(JSONObject("""{"groups":["arch","owl"]}""")).isError)
        assertTrue(a.specs.any { it.name == "arch_run" })
        assertFalse(b.specs.any { it.name == "arch_run" })
        assertFalse(a.specs.any { it.name == "android_screen_read" })
        assertFalse(a.load(JSONObject("""{"groups":["android_screen"]}""")).isError)
        assertEquals(tools, a.specs)
    }

    @Test fun commonTasksHaveTheirToolsOnTheFirstRequest() {
        fun offers(prompt: String, tool: String) = EtaToolCatalog(tools, prompt, false).specs.any { it.name == tool }
        assertTrue(offers("создай виджет часов", "owl_write"))
        assertTrue(offers("check this repository in Arch", "arch_run"))
        assertTrue(offers("покажи что на экране", "android_screen_read"))
        assertTrue(offers("сравни OWL и терминал", "arch_run"))
        assertEquals(tools, EtaToolCatalog(tools, "", true).specs)
        assertEquals(tools.take(3), EtaToolCatalog(tools.take(3), "", false).specs)
    }

    @Test fun parseReportedUsageWithoutChargingCacheTwice() {
        val report = JSONObject("""{"usage":{"prompt_tokens":70,"completion_tokens":12,"prompt_tokens_details":{"cached_tokens":52}}}""")
        assertEquals(82L, report.reportedTokens())
        assertEquals(EtaTokenBreakdown(70, 12, 52), report.tokenBreakdown())
        val second = JSONObject("""{"usage":{"input_tokens":8,"output_tokens":4,"input_tokens_details":{"cached_tokens":0}}}""")
        assertEquals(EtaTokenBreakdown(78, 16, 52), report.tokenBreakdown()!! + second.tokenBreakdown()!!)
        assertNull(JSONObject("""{"usage":{"total_tokens":99}}""").tokenBreakdown())
        assertNull(JSONObject("""{"usage":{"prompt_tokens":1,"completion_tokens":2,"prompt_tokens_details":{"cached_tokens":3}}}""").tokenBreakdown()?.cached)
        assertNull(JSONObject("""{"usage":{"input_tokens":-1,"output_tokens":2}}""").tokenBreakdown())
        assertNull(JSONObject("""{"usage":{"input_tokens":1,"output_tokens":2.5}}""").tokenBreakdown())
    }
}
