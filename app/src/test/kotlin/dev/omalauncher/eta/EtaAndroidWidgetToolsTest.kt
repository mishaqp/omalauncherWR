package dev.omalauncher.eta

import dev.omalauncher.appwidgets.NativeWidgetRequest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAndroidWidgetToolsTest {
    @Test fun anApplyWaitsForVisibilityBeforeCallingTheHostOnce() = runBlocking {
        var visible = false
        var checks = 0
        var calls = 0
        val tool = EtaAndroidWidgetTools({ visible }, waitForWindow = { _, plan ->
            assertEquals("plan-1", plan)
            checks++
            visible = true
            true
        }) { _, _ ->
            assertTrue(visible)
            calls++
            JSONObject().put("status","placed").put("page",1)
        }
        val result = tool.execute("android_widgets", JSONObject("""{"action":"apply","plan":"plan-1"}"""))
        assertFalse(result.isError)
        assertEquals(1, checks)
        assertEquals(1, calls)
        val hidden = EtaAndroidWidgetTools({ false }, waitForWindow = { _, _ -> false }) { _, _ ->
            error("do not start the host on timeout")
        }
        assertTrue(hidden.execute("android_widgets", JSONObject("""{"action":"apply","plan":"plan-1"}""")).isError)
    }

    @Test fun rejectedWidgetArgumentsGiveUsableReadExamplesWithoutRunningAnAction() = runBlocking {
        val called = mutableListOf<String>()
        val tool = EtaAndroidWidgetTools({ true }) { request, _ ->
            called.add(request.action)
            JSONObject()
        }
        for (invalid in listOf("{}", """{"action":"inspect","page":"2"}""",
            """{"action":"list","next_offset":20}""", """{"action":"apply","plan":"secret","page":2}""")) {
            val result = tool.execute("android_widgets", JSONObject(invalid))
            assertTrue(result.isError)
            assertFalse(result.text.contains("secret"))
            val error = JSONObject(result.text)
            assertEquals("INVALID_WIDGET_ARGUMENTS", error.getString("code"))
            val examples = error.getJSONArray("examples")
            assertEquals(listOf("inspect", "list"), (0 until examples.length()).map {
                NativeWidgetRequest.parse(examples.getJSONObject(it)).action
            })
        }
        assertTrue(called.isEmpty())
    }

    @Test fun providerContinuationUsesTheLiveGridAndPreservesTheFilter() = runBlocking {
        val tool = EtaAndroidWidgetTools({ true }) { _, _ ->
            JSONObject("""{"page":3,"providers":[],"next_offset":40}""")
        }
        val first = tool.execute("android_widgets", JSONObject("""{"action":"list","query":"Clock","offset":20}"""))
        val next = NativeWidgetRequest.parse(JSONObject(first.text).getJSONObject("next_read"))
        assertEquals("list", next.action)
        assertEquals(3, next.page)
        assertEquals(40, next.offset)
        assertEquals("Clock", next.query)
    }

    @Test fun followUpReadsCheckSetupAndTheDestinationWithoutReplayingApply() = runBlocking {
        var state = "awaiting_user"
        val tool = EtaAndroidWidgetTools({ true }) { _, _ ->
            JSONObject().put("status", state).put("plan", "receipt").put("page", 4)
                .put("in_layout", state == "placed")
        }
        val result = tool.execute("android_widgets", JSONObject("""{"action":"apply","plan":"receipt"}"""))
        val status = JSONObject(result.text).getJSONObject("next_read")
        assertEquals("status", NativeWidgetRequest.parse(status).action)
        assertEquals("receipt", status.getString("plan"))
        state = "placed"
        val placed = JSONObject(tool.execute("android_widgets", status).text)
        assertTrue(placed.getBoolean("in_layout"))
        val check = NativeWidgetRequest.parse(placed.getJSONObject("next_read"))
        assertEquals("inspect", check.action)
        assertEquals(4, check.page)
        state = "cancelled"
        assertFalse(JSONObject(tool.execute("android_widgets", status).text).has("next_read"))
    }

    @Test fun widgetPlansBelongToOneToolSessionAndBackgroundApplyNeverReachesTheHost() = runBlocking {
        var visible = false
        val owners = mutableListOf<String>()
        fun tools() = EtaAndroidWidgetTools({ visible }) { request, owner ->
            owners.add(owner)
            JSONObject().put("action", request.action)
        }
        val tool = tools()
        val name = tool.specs.single().name
        val apply = JSONObject().put("action", "apply").put("plan", "token")
        assertTrue(tool.execute(name, apply).isError)
        assertTrue(owners.isEmpty())
        assertFalse(tool.execute(name, JSONObject().put("action", "inspect")).isError)
        visible = true
        assertFalse(tool.execute(name, apply).isError)
        assertFalse(tools().execute(name, apply).isError)
        assertEquals(owners[0], owners[1])
        assertNotEquals(owners[1], owners[2])
        assertTrue(tool.execute(name, JSONObject().put("action", "remove")).isError)
    }

    @Test fun apiAndCliDistinguishInspectionPreviewAndApplication() {
        for ((action, category) in mapOf("inspect" to EtaToolCategory.Read, "list" to EtaToolCategory.Read,
            "preview" to EtaToolCategory.Preview, "apply" to EtaToolCategory.Write, "status" to EtaToolCategory.Read)) {
            assertEquals(category, etaApiToolCategory("android_widgets", JSONObject().put("action", action)).category)
            val cli = JSONObject().put("command", "omalauncher android-widgets $action")
            assertEquals(category, etaApiToolCategory("arch_run", cli).category)
        }
    }
}
