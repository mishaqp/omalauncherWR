package dev.omalauncher.eta

import dev.omalauncher.appwidgets.NativeWidgetRequest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAndroidWidgetToolsTest {
    @Test fun widgetPlansBelongToOneToolSessionAndBackgroundApplyNeverReachesTheHost() = runBlocking {
        var visible = false
        val owners = mutableListOf<String>()
        fun tools() = EtaAndroidWidgetTools({ visible }) { args, owner ->
            val request = NativeWidgetRequest.parse(args)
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
