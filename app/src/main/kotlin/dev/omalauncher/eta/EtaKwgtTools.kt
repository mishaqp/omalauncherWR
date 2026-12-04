package dev.omalauncher.eta

import dev.omalauncher.Runtime
import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.widgets.FaceFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class EtaKwgtTools(
    private val target: String?,
    private val native: suspend (List<String>, ByteArray?) -> Answer,
    private val seed: suspend (String) -> JSONObject?,
) : EtaTools {
    constructor(runtime: Runtime, target: String?) : this(target,
        { args, bytes -> runtime.kwgt.handle(args, nativeDesign = true, preset = bytes) }, runtime.kwgt::nativeDesignSeed)

    private data class Location(val screen: String, val page: Int, val face: String?, val widget: Int?)
    private data class Draft(val token: String, val location: Location, val info: JSONObject, var preset: JSONObject?) {
        val apps = mutableMapOf<String, JSONObject>()
        var designed = false
        var receipt: String? = null
        var lastCommit: List<String>? = null
    }

    private val requests = mutableMapOf<String, Draft>()
    override val specs = kwgtToolSpecs()

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = try {
        when (name) {
            "kwgt_capabilities" -> {
                require(arguments.length() == 0) { "kwgt_capabilities takes no arguments." }
                native(listOf("capabilities"), null).etaResult()
            }
            "kwgt_inspect" -> readWidget("inspect", arguments)
            "kwgt_preview" -> readWidget("preview", arguments)
            "kwgt_begin" -> begin(arguments)
            "kwgt_apps" -> lookup(arguments)
            "kwgt_design" -> design(arguments)
            "kwgt_check" -> submit(arguments, checkOnly = true)
            "kwgt_commit" -> submit(arguments, checkOnly = false)
            else -> etaError("Unknown KWGT tool.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        etaError(e.message ?: "The KWGT operation failed.")
    }

    private suspend fun readWidget(command: String, args: JSONObject): EtaToolResult {
        require(args.only("id")) { "Supply only an exact Android widget ID." }
        val id = args.kwgtInteger("id", 1..Int.MAX_VALUE)
        require(target == null || target == "kwgt:$id") { "Use the KWGT widget selected for this chat." }
        return native(listOf(command, id.toString()), null).etaResult()
    }

    private suspend fun begin(args: JSONObject): EtaToolResult {
        require(args.only("request", "screen", "page", "face", "id")) { "Unexpected KWGT draft field." }
        val request = args.word("request", 64)
        val loc = Location(args.word("screen", 15), args.kwgtInteger("page", Int.MIN_VALUE..Int.MAX_VALUE),
            if (args.has("face")) args.word("face", 255) else null, if (args.has("id")) args.kwgtInteger("id", 1..Int.MAX_VALUE) else null)
        require(target == null || (loc.widget != null && target == "kwgt:${loc.widget}") ||
            (loc.widget == null && loc.face != null && target == loc.face)) { "This action does not match the selected widget or face." }
        requests[request]?.let {
            require(it.location == loc) { "This request already has a different destination." }
            return summary(it)
        }
        require(requests.size < 24) { "This chat has reached its KWGT draft limit." }
        val pagesResult = native(listOf("pages"), null).etaResult()
        if (pagesResult.isError) return pagesResult
        val pages = JSONObject(pagesResult.text)
        require(pages.getString("screen") == loc.screen) { "The active screen changed. Read launcher_state again." }
        val entries = pages.getJSONArray("pages")
        val page = (0 until entries.length()).map(entries::getJSONObject).firstOrNull { it.getInt("page") == loc.page }
        require(page != null || (loc.widget == null && loc.face == null && pages.getInt("newGridPage") == loc.page)) { "That page is no longer available." }
        require((page?.opt("face") as? String) == loc.face) { "Include the exact face filename for this page." }
        val located = loc.widget?.let { id ->
            val widgets = page!!.getJSONArray("kwgt")
            requireNotNull((0 until widgets.length()).map(widgets::getJSONObject).singleOrNull { it.getInt("id") == id }) {
                "That KWGT is no longer on the specified page."
            }
        }
        val command = if (loc.widget == null) listOf("begin", loc.face ?: loc.page.toString()) else listOf("edit", loc.widget.toString())
        val result = native(command, null).etaResult()
        if (result.isError) return result
        val info = JSONObject(result.text)
        require(info.optString("screen") == loc.screen && info.getInt("page") == loc.page && info.opt("face") as? String == loc.face) {
            "The KWGT destination changed while opening."
        }
        val token = info.getString("draftId")
        require(UUID.fromString(token).toString() == token) { "Invalid native KWGT draft token." }
        val previous = if (loc.widget == null) null else requireNotNull(seed(token)) { "There is no confirmed preset for this widget." }
        require(previous == null || previous.toString().toByteArray().size <= 256 * 1024) { "This preset exceeds Eta's 256 KiB editing limit." }
        if (previous != null) {
            val label = located?.opt("title") as? String
            val presetTitle = previous.getJSONObject("preset_info").getString("title")
            info.put("identityAtOpen", JSONObject().put("launcherLabel", label ?: JSONObject.NULL)
                .put("confirmedPresetTitle", presetTitle).put("labelMismatch", label?.let { it != presetTitle } ?: JSONObject.NULL))
        }
        info.remove("draftDir")
        info.remove("seedDir")
        val draft = Draft(token, loc, info, previous)
        requests[request] = draft
        return summary(draft)
    }

    private fun summary(draft: Draft): EtaToolResult {
        val info = JSONObject(draft.info.toString())
        draft.preset?.let {
            val meta = it.getJSONObject("preset_info")
            info.put("design", JSONObject().put("title", meta.getString("title")).put("width", meta.getInt("width"))
                .put("height", meta.getInt("height")).put("layers", it.getJSONObject("preset_root").getJSONArray("viewgroup_items").length()))
        }
        draft.receipt?.let { info.put("alreadyCommitted", JSONObject(it)) }
        return EtaToolResult(info.toString())
    }

    private fun here(args: JSONObject): Draft {
        val token = args.word("draft", 36)
        return requireNotNull(requests.values.firstOrNull { it.token == token }) { "Use this chat's draftId from kwgt_begin." }
    }

    private suspend fun lookup(args: JSONObject): EtaToolResult {
        require(args.only("draft", "query")) { "Use draft and query." }
        val draft = here(args)
        val result = native(listOf("apps", draft.token, args.word("query", 255)), null).etaResult()
        if (result.isError) return result
        val rows = JSONArray(result.text)
        val safe = JSONArray()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val component = row.getString("component")
            if (draft.apps.size >= 128 && component !in draft.apps) continue
            draft.apps[component] = row.getJSONObject("tap")
            safe.put(JSONObject().put("component", component).put("label", row.getString("label")))
        }
        return EtaToolResult(safe.toString())
    }

    private fun design(args: JSONObject): EtaToolResult {
        require(args.only("draft", "recipe")) { "Use draft and recipe." }
        val draft = here(args)
        require(draft.receipt == null) { "This draft is already committed. Open an edit using the placed widget ID." }
        val recipe = requireNotNull(args.optJSONObject("recipe")) { "recipe must be an object." }
        require(recipe.toString().toByteArray().size <= 32 * 1024) { "Use a KWGT recipe of at most 32 KiB." }
        draft.preset = EtaKwgtRecipe.build(draft.preset, recipe, draft.apps)
        draft.designed = true
        return summary(draft)
    }

    private suspend fun submit(args: JSONObject, checkOnly: Boolean): EtaToolResult {
        require(args.only("draft", "grid", "frame")) { "Use draft and a grid or face placement for a new widget." }
        val draft = here(args)
        require(draft.designed) { "Use kwgt_design to stage the requested design first." }
        require(!checkOnly || draft.receipt == null) { "This draft is already committed. Use kwgt_inspect for the placed widget." }
        val loc = draft.location
        val operation = if (checkOnly) "check" else "apply"
        val command = when {
            loc.widget != null -> {
                require(!args.has("grid") && !args.has("frame")) { "Editing keeps the widget ID and placement. Omit grid and frame." }
                listOf(operation, draft.token)
            }
            checkOnly && !args.has("grid") && !args.has("frame") -> listOf(operation, draft.token)
            args.has("grid") && !args.has("frame") -> {
                val grid = requireNotNull(args.optJSONObject("grid")) { "grid must be an object." }
                require(grid.only("columns", "rows", "x", "y") && grid.has("x") == grid.has("y")) { "Grid takes columns, rows, and optionally both x and y." }
                val coords = mutableListOf(operation, draft.token, grid.kwgtInteger("columns", 1..1024).toString(), grid.kwgtInteger("rows", 1..1024).toString())
                if (grid.has("x")) coords.addAll(listOf(grid.kwgtInteger("x", 0..1023).toString(), grid.kwgtInteger("y", 0..1023).toString()))
                coords
            }
            args.has("frame") && !args.has("grid") && loc.face != null -> {
                val frame = requireNotNull(args.optJSONObject("frame")) { "frame must be an object." }
                require(frame.only("width", "height", "left", "top")) { "Use width, height, left, and top for a face frame." }
                val words = listOf("width", "height", "left", "top").map { frame.word(it, 48) }
                require(FaceFrame.parse(words) != null) { "Invalid face frame. Example: 80%, 88dp, center, bottom-16dp." }
                listOf("$operation-free", draft.token) + words
            }
            else -> return etaError("A new widget requires one grid placement, or one free frame on a face.")
        }
        draft.receipt?.let {
            require(draft.lastCommit == command) { "This widget is already placed; move it using kwgt_layout." }
            return EtaToolResult(JSONObject().put("alreadyCommitted", JSONObject(it)).toString())
        }
        currentCoroutineContext().ensureActive()
        val result = native(command, requireNotNull(draft.preset).toString().toByteArray()).etaResult()
        if (!checkOnly && !result.isError) {
            draft.lastCommit = command
            draft.receipt = result.text
        }
        return result
    }

    private fun JSONObject.word(key: String, max: Int): String {
        val text = opt(key) as? String
        require(text != null && text.isNotBlank() && text.length <= max && text.none(Char::isISOControl)) { "Invalid or missing $key." }
        return text
    }
}
