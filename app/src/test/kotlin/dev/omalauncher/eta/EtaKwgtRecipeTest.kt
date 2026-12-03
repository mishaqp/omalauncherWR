package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaKwgtRecipeTest {
    private val clock = "com.example.clock/.Main"
    private val verified = JSONObject("""{"type":"SINGLE_TAP","action":"LAUNCH_APP","intent":"native lookup result"}""")
    private val create = JSONObject("""{"title":"Orbit","width":420,"height":210,"layers":[{"type":"circle","width":86,"height":86,"color":"#FFFFCC00"},{"type":"clock","size":50,"x":10,"y":14}]}""")

    @Test fun buildsUnlockedLayeredPresetWithRealClockAndOnlyResolvedTaps() {
        create.put("tapApp", clock)
        val result = EtaKwgtRecipe.build(null, create, mapOf(clock to verified))
        assertEquals(11, result.getJSONObject("preset_info").getInt("version"))
        val root = result.getJSONObject("preset_root")
        assertEquals("CIRCLE", root.getJSONArray("viewgroup_items").getJSONObject(0).getString("shape_type"))
        assertEquals("\$df(HH:mm)\$", root.getJSONArray("viewgroup_items").getJSONObject(1).getString("text_expression"))
        assertEquals("native lookup result", root.getJSONArray("internal_events").getJSONObject(0).getString("intent"))
        assertThrows(IllegalArgumentException::class.java) { EtaKwgtRecipe.build(null, create, emptyMap()) }
    }

    @Test fun editsPreserveExistingLayersAssetsAndOtherTouchActions() {
        val existing = EtaKwgtRecipe.build(null, create, emptyMap())
        val root = existing.getJSONObject("preset_root").put("internal_events", JSONArray("""[{"type":"DOUBLE_TAP","action":"VIBRATE"},{"type":"SINGLE_TAP","action":"KUSTOM_ACTION"}]"""))
        root.getJSONArray("viewgroup_items").getJSONObject(0).put("custom_asset", "kfile://org.kustom.provider/bitmaps/old.png")
        val edited = EtaKwgtRecipe.build(existing, JSONObject().put("tapApp", clock), mapOf(clock to verified)).getJSONObject("preset_root")
        assertEquals(root.getJSONArray("viewgroup_items").toString(), edited.getJSONArray("viewgroup_items").toString())
        assertEquals("DOUBLE_TAP", edited.getJSONArray("internal_events").getJSONObject(0).getString("type"))
        assertEquals(2, edited.getJSONArray("internal_events").length())
        assertEquals("KUSTOM_ACTION", root.getJSONArray("internal_events").getJSONObject(1).getString("action"))
    }

    @Test fun rejectsUnknownActionsExecutableTextOversizedCanvasAndMissingLayers() {
        fun reject(json: JSONObject) = assertThrows(IllegalArgumentException::class.java) { EtaKwgtRecipe.build(null, json, emptyMap()) }
        reject(JSONObject(create.toString()).put("intent", "arbitrary"))
        reject(JSONObject(create.toString()).put("width", "20"))
        reject(JSONObject(create.toString()).put("height", 8193))
        reject(JSONObject(create.toString()).put("layers", JSONArray()))
        reject(JSONObject(create.toString()).put("layers", JSONArray().put(JSONObject().put("type","text").put("text","\$sh(echo hi)\$"))))
        reject(JSONObject(create.toString()).put("layers", JSONArray().put(JSONObject().put("type","text").put("text","x".repeat(513)))))
        reject(JSONObject(create.toString()).put("layers", JSONArray().put(JSONObject().put("type","text").put("text","hi").put("tapApp","unverified"))))
    }

    @Test fun layerTapOnlyRemovesRootEditorInterceptorAndRetainsOtherActions() {
        val base = EtaKwgtRecipe.build(null, create, emptyMap())
        base.getJSONObject("preset_root").put("internal_events", JSONArray("""[{"type":"SINGLE_TAP","action":"KUSTOM_ACTION","kustom_action":"ADVANCED_EDITOR"},{"type":"DOUBLE_TAP","action":"VIBRATE"}]"""))
        val layers = JSONArray().put(JSONObject().put("type", "battery").put("tapApp", clock))
        val root = EtaKwgtRecipe.build(base, JSONObject().put("layers", layers), mapOf(clock to verified)).getJSONObject("preset_root")
        assertEquals("DOUBLE_TAP", root.getJSONArray("internal_events").getJSONObject(0).getString("type"))
        assertEquals(1, root.getJSONArray("internal_events").length())
        val cell = root.getJSONArray("viewgroup_items").getJSONObject(0)
        assertEquals("\$bi(level)\$%", cell.getString("text_expression"))
        assertEquals("LAUNCH_APP", cell.getJSONArray("internal_events").getJSONObject(0).getString("action"))
    }
}
