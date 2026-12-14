package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.home.GridBounds
import dev.omalauncher.ui.home.MeasuredGrid
import dev.omalauncher.ui.home.PageWallpapers
import dev.omalauncher.ui.home.homeBarsOn
import dev.omalauncher.ui.home.onlyPageChanged
import dev.omalauncher.ui.home.pruneWallpapers
import dev.omalauncher.ui.home.tilesOn
import dev.omalauncher.ui.settings.widgetDimensions
import dev.omalauncher.ui.settings.widgetMinimums
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.PanelKind
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.canCopyToPanel
import dev.omalauncher.widgets.copyToPanel
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.showPanelWidget
import java.nio.file.FileAlreadyExistsException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class EtaHomePageTools(private val runtime: Runtime, private val context: Context) : EtaTools {
    private val engine get() = runtime.widgets
    private var page: Int? = null
    private var inspection: Inspection? = null
    private var proposal: Proposal? = null

    private data class Inspection(
        val before: GridSnapshot,
        val measured: MeasuredGrid,
        val minimums: Map<String, Pair<Int, Int>>,
        val dimensions: Map<String, WidgetDimensions>,
        val revision: String = UUID.randomUUID().toString(),
    )

    private data class Copy(val slot: PanelKind, val source: WidgetSpec)

    private data class Proposal(
        val after: GridSnapshot, val bounds: GridBounds, val copy: Copy? = null, val id: String = UUID.randomUUID().toString(),
    )

    private var images: List<EtaAttachment.Image> = emptyList()

    fun beginRequest(attachments: List<EtaAttachment.Image>) {
        images = attachments
        page = engine.activePage.takeIf { engine.layout.screen == Screen.MAIN && it > 0 }
        inspection = null
        proposal = null
    }

    override val specs = listOf(EtaToolSpec("home_page",
        "Edit the active main grid only. inspect lists anonymous tile IDs and a revision. preview with that revision computes a layout without saving. " +
            "Pass columns and rows together (0 rows = auto), optional bar visibility, panels mode and/or moves with zero-based x/y and optional w/h. " +
            "For requested wallpaper on this page set wallpaper_image to a current image index (1-based), 0 resets to inherited. " +
            "For a separate preview of an OWL copy, pass only revision, widget_id and slot. Copies a local visual widget into a free page slot. " +
            "Review all positions including any reflow. Only for a requested change, apply the returned single-use plan. Inspect again after changes. " +
            "Existing shortcuts, folders and bindings stay on this page. Use android_widgets for Android widget additions or transfers.",
        JSONObject("""
        {"type":"object","additionalProperties":false,"required":["action"],"properties":{
          "action":{"type":"string","enum":["inspect","preview","apply"]},"revision":{"type":"string"},"plan":{"type":"string"},
          "wallpaper_image":{"type":"integer","minimum":0,"maximum":2},
          "columns":{"type":"integer","minimum":4,"maximum":12},"rows":{"type":"integer","minimum":0,"maximum":20},
          "prompt":{"type":"boolean"},"now":{"type":"boolean"},"dock":{"type":"boolean"},
          "widget_id":{"type":"integer"},"slot":{"type":"string","enum":["now","dock","combined"]},
          "panels":{"type":"string","enum":["auto","native","separate","combined"]},
          "moves":{"type":"array","items":{"type":"object","additionalProperties":false,"required":["id","x","y"],
            "properties":{"id":{"type":"integer"},"x":{"type":"integer"},"y":{"type":"integer"},"w":{"type":"integer"},"h":{"type":"integer"}}}}
        }}
        """)))

    private fun active(number: Int) = engine.loaded && engine.layout.screen == Screen.MAIN && engine.activePage == number &&
        engine.layout.owner(engine.itemsOn(number)) == null

    private fun Inspection.bounds(number: Int, design: PageDesign): GridBounds {
        val bars = runtime.homeBarsOn(number, engine.adjacentPage, design)
        return measured.viewport?.bounds(bars, 0, measured.bounds.portraitRows) ?: measured.bounds
    }

    private fun Inspection.valid(number: Int) = active(number) && runtime.measuredGrids[Screen.MAIN] == measured &&
        runtime.widgetMinimums() == minimums && runtime.widgetDimensions() == dimensions

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = try {
        EtaToolResult(run(arguments).toString())
    } catch (_: FileAlreadyExistsException) {
        etaError("That panel already exists. Existing panels cannot be overwritten by this tool.")
    } catch (failure: IllegalArgumentException) {
        etaError(failure.message ?: "Invalid page settings.")
    }

    private fun copyRequest(args: JSONObject, number: Int, before: GridSnapshot): Copy {
        require(args.only("action", "revision", "widget_id", "slot")) { "Preview one widget copy separately." }
        require(runtime.style.style[Style.CUSTOM_BARS]) { "Custom OWL panels are disabled in Style." }
        val slot = requireNotNull(PanelKind.entries.find { it.id == args.opt("slot") }) { "Choose now, dock or combined." }
        val id = requireNotNull(args.opt("widget_id") as? Int) { "Select a widget ID from inspect." }
        val tile = requireNotNull(before.tilesOn(number)?.tiles?.getOrNull(id) as? WidgetTile) { "Select an OWL widget." }
        val source = requireNotNull(engine.specs.singleOrNull { it.file.name == tile.file && it.canCopyToPanel() }) {
            "Only ordinary OWL widgets without Terminal and Browser can be inserted."
        }
        require(engine.specs.none { it.file.name == slot.file(number) }) { "That page slot already has a panel." }
        return Copy(slot, source)
    }

    private suspend fun run(args: JSONObject): JSONObject {
        val number = requireNotNull(page?.takeIf(::active)) { "Use a general chat on the active main grid page." }
        val home = engine.home
        val before = requireNotNull(home.gridSnapshot()) { "Layout unavailable. Check layout and style errors." }
        if (args.opt("action") == "inspect") {
            require(args.only("action")) { "Use inspect without other arguments." }
            require(before.tilesOn(number) != null) { "Page is not an editable grid." }
            val measured = requireNotNull(runtime.measuredGrids[Screen.MAIN]) { "Open Home to measure this grid first." }
            val previous = inspection
            val current = if (previous != null && previous.before == before && previous.valid(number)) previous
                else Inspection(before, measured, runtime.widgetMinimums(), runtime.widgetDimensions())
            inspection = current
            proposal = null
            return before.etaPageInfo(number).put("revision", current.revision).put("image_count", images.size)
        }
        val current = requireNotNull(inspection) { "Inspect the page in this request first." }
        require(before == current.before && current.valid(number)) { "The page changed. Inspect it again." }
        when (args.opt("action")) {
            "preview" -> {
                proposal = null
                require(args.opt("revision") == current.revision) { "Use the latest inspection revision." }
                if (args.has("widget_id") || args.has("slot")) {
                    val copy = copyRequest(args, number, before)
                    val design = before.design(number).showPanelWidget(copy.slot)
                    val next = Proposal(before, current.bounds(number, design), copy)
                    proposal = next
                    return JSONObject().put("status", "preview").put("page", number).put("plan", next.id)
                        .put("copy", copy.source.file.name).put("slot", copy.slot.id).put("panels", design.panels)
                        .put("preservesOriginal", true).put("changes", "A separate instance runs in the selected slot.")
                }
                val tokens = if (args.has("wallpaper_image")) images.map { sha256Hex(it.jpeg) } else emptyList()
                val design = etaPageDesign(before.design(number), args, tokens)
                val bounds = current.bounds(number, design)
                val after = withContext(Dispatchers.Default) {
                    etaPlanHomePage(before, number, design, args, bounds, current.minimums, current.dimensions)
                }
                val info = after.etaPageInfo(number).putOpt("wallpaper_image", args.opt("wallpaper_image"))
                if (before == after) return info.put("status", "unchanged")
                require(before.onlyPageChanged(after, number)) { "Cannot change other pages." }
                val next = Proposal(after, bounds)
                proposal = next
                return info.put("status", "preview").put("plan", next.id)
            }
            "apply" -> {
                val next = requireNotNull(proposal) { "Preview a layout first." }
                require(args.only("action", "plan") && args.opt("plan") == next.id) { "Use only the most recent plan." }
                proposal = null
                inspection = null
                val job = currentCoroutineContext()
                job.ensureActive()
                next.copy?.let { copy ->
                    val program = requireNotNull(copy.source.program)
                    val saved = runtime.copyToPanel(number, copy.slot, copy.source, { validateEtaVisualProgram(program, it) }) {
                        job.ensureActive()
                        current.valid(number) && home.gridSnapshot() == before
                    }
                    require(saved) { "The page or source changed. Inspect again." }
                    return JSONObject().put("page", number).put("status", "saved").put("file", copy.slot.file(number))
                        .put("render", "pending").put("undo", "Remove the copy in the page editor")
                }
                val wallpaper = next.after.design(number).wallpaper
                val changed = wallpaper != before.design(number).wallpaper
                if (changed && wallpaper.isNotEmpty()) {
                    val image = requireNotNull(images.firstOrNull { sha256Hex(it.jpeg) == wallpaper })
                    val token = withContext(Dispatchers.IO) { PageWallpapers.save(context.filesDir) { it.write(image.jpeg) } }
                    require(token == wallpaper) { "The attachment changed. Inspect again." }
                }
                val saved = home.commitGrid(before, next.after, undo = false) {
                    job.ensureActive()
                    current.valid(number) && current.bounds(number, next.after.design(number)) == next.bounds
                }
                require(saved) { "Page not saved. Inspect the live grid before trying again." }
                if (changed) context.pruneWallpapers(before.design(number).wallpaper, wallpaper)
                return JSONObject().put("page", number).put("status", "saved").put("undo", "Page editor")
                    .put("hasWallpaper", wallpaper.isNotEmpty())
            }
            else -> throw IllegalArgumentException("Use inspect, preview or apply.")
        }
    }
}
