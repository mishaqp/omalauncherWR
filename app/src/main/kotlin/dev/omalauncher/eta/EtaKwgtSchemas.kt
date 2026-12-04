package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal fun kwgtToolSpecs(): List<EtaToolSpec> {
    fun obj(vararg pairs: Pair<String, JSONObject>, required: List<String> = pairs.map { it.first }) =
        JSONObject().put("type", "object").put("properties", JSONObject(pairs.toMap()))
            .put("required", JSONArray(required)).put("additionalProperties", false)
    val str = JSONObject().put("type", "string")
    val num = JSONObject().put("type", "integer")
    val type = JSONObject().put("type", "string").put("enum", JSONArray(EtaKwgtRecipe.types))
    val layer = obj("type" to type, "text" to str, "size" to num, "align" to str, "x" to num, "y" to num, "color" to str,
        "width" to num, "height" to num, "tapApp" to str, required = listOf("type"))
    val layers = JSONObject().put("type", "array").put("minItems", 1).put("maxItems", 48).put("items", layer)
    val recipe = obj("title" to str, "width" to num, "height" to num, "tapApp" to str, "layers" to layers, required = emptyList())
    val grid = obj("columns" to num, "rows" to num, "x" to num, "y" to num, required = listOf("columns", "rows"))
    val frame = obj("width" to str, "height" to str, "left" to str, "top" to str)
    return listOf(
        EtaToolSpec("kwgt_capabilities", "Read installed Kustom products and native KWGT bridge capabilities. Nothing opens or changes. Local widget creation does not require the Remote Editor, root, or tokens. Do not interpret presence as proof of data permissions or compatibility for companion products.", obj()),
        EtaToolSpec("kwgt_preview", "Request an optional Kustom thumbnail for an exact placed KWGT widget ID. The file may be unavailable or cached and cannot prove that a tap worked. Use kwgt_inspect for authoritative identity and placement metadata.", obj("id" to num)),
        EtaToolSpec("kwgt_inspect", "Read the exact KWGT ID on the active screen from launcher_state, or the selected kwgt:ID. Compare launcherLabel and confirmedPresetTitle before editing. A confirmed archive matches the title reported by Kustom. archivedPresetFormat and archivedFlowCount describe that archive only. They are not a readback of live Kustom layers, data or Flow execution. Inspection never opens, binds or modifies a widget.", obj("id" to num)),
        EtaToolSpec("kwgt_begin", "Begin one new KWGT design or edit a confirmed Omalauncher KWGT by ID. Read launcher_state for the exact screen, page, and face filename (required on a face). For a new regular page use the reported newGridPage. Reuse the same request label for retries of the same requested widget. Keep the returned draftId.", obj("request" to str, "screen" to str, "page" to num, "face" to str, "id" to num, required = listOf("request","screen","page"))),
        EtaToolSpec("kwgt_apps", "Find installed Android launcher activities in KWGT's own profile for the requested tap. If ambiguous, ask which component. Pass the exact returned component as tapApp. Nothing opens on lookup.", obj("draft" to str, "query" to str)),
        EtaToolSpec("kwgt_design", "Stage a KWGT format 11 visual design. New widgets require title, canvas width and height in Kustom units, and 1–48 layers from back to front. Text uses plain text or the named data types; size and center-relative x/y are Kustom units, align is LEFT/CENTER/RIGHT and color is #AARRGGBB. Shapes need width and height. Omit a background shape for transparency. Set tapApp on the recipe or a layer to an exact kwgt_apps component. Existing edits preserve omitted fields and assets; specifying layers replaces the layer list. Use kwgt_commit to apply.", obj("draft" to str, "recipe" to recipe)),
        EtaToolSpec("kwgt_check", "Validate a staged draft using the same preset and asset checks as commit, and optionally check a new grid or free placement against the current layout. Omit placement when editing an existing ID. Nothing is bound, opened or installed. This does not confirm import, rendering or interaction in Kustom.", obj("draft" to str, "grid" to grid, "frame" to frame, required = listOf("draft"))),
        EtaToolSpec("kwgt_commit", "Apply the staged KWGT preset via native Android widget binding and KWGT confirmation. New: specify grid columns/rows, optionally zero-based x/y; or face frame, e.g. 80%, 88dp, center, bottom-16dp. Edit: omit placement to retain the ID and layout. If Android asks for approval, report that. Retry the same draft after an interruption.", obj("draft" to str, "grid" to grid, "frame" to frame, required = listOf("draft"))),
    )
}
