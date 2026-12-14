package dev.omalauncher.appwidgets

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.lang.sha256Hex
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

@MainThread
internal class NativeWidgetService(private val runtime: Runtime, private val context: Context) {
    private val engine get() = runtime.widgets
    private val host get() = runtime.androidWidgets
    private val plans = NativeWidgetPlans<Change>(SystemClock::elapsedRealtime)
    private var window: ComponentActivity? = null

    private data class Change(
        val before: GridSnapshot,
        val grid: WidgetGrid,
        val source: AndroidWidgetItem?,
        val target: AndroidWidgetItem,
        val cell: Cell,
        val dimensions: WidgetDimensions,
        val configure: Boolean,
        val emptiesPage: Boolean,
    )

    fun track(activity: ComponentActivity) {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                window = activity
            }

            override fun onPause(owner: LifecycleOwner) {
                if (window === activity) window = null
            }
        })
    }

    private fun pages() = engine.pages.filter { number -> number > 0 && engine.itemsOn(number).none { it.isFace } }

    private fun geometry(page: Int): WidgetGrid {
        require(engine.loaded && engine.home.ready && engine.layout.screen == Screen.MAIN && page in pages()) {
            "Choose an existing main grid page. Full-screen OWL faces cannot host Android widgets."
        }
        return requireNotNull(engine.layout.geometryForPage(page)?.takeIf {
            it.columns == engine.layout.columnsForPage(page) && it.columns > 0 && it.rows > 0
        }) { "Open the target Home page to measure it first." }
    }

    private fun snapshot() = requireNotNull(engine.home.gridSnapshot()) { "Check the layout and style, then reopen Home." }

    private fun occupied(page: Int, except: String? = null) =
        engine.itemsOn(page).filter { it.key != except }.map { item ->
            requireNotNull(engine.layout.cell(item.key)) { "Open this page to finish placing its tiles first." }
        }

    private fun personalProfile() = context.getSystemService(UserManager::class.java).getSerialNumberForUser(Process.myUserHandle())

    private fun label(value: String) = value.filterNot(Char::isISOControl).take(100)

    private fun id(key: String) = sha256Hex(key.toByteArray()).take(32)

    private fun Cell.json() = JSONObject().put("x", x).put("y", y).put("w", w).put("h", h)

    private fun Pair<Int, Int>.sizeJson() = JSONObject().put("w", first).put("h", second)

    private fun JSONObject.sizes(spans: WidgetSpans?) = apply {
        if (spans != null) put("min", spans.minimum.sizeJson()).put("preferred", spans.preferred.sizeJson())
            .put("max", spans.maximum.sizeJson())
    }

    private fun overview(page: Int, grid: WidgetGrid) = JSONObject()
        .put("page", page).put("grid_pages", JSONArray(pages()))
        .put("columns", grid.columns).put("rows", grid.rows).put("turned", grid.turned)

    private fun inspect(page: Int, grid: WidgetGrid, catalog: List<WidgetChoice>): JSONObject {
        val profile = personalProfile()
        val byKey = catalog.associateBy { it.key }
        val tiles = engine.itemsOn(page).map { item ->
            val tile = engine.layout.cell(item.key)?.json() ?: JSONObject().put("unplaced", true)
            if (item is AndroidWidgetItem && item.profile == profile) {
                val key = "${item.profile}:${item.provider}"
                val info = host.dimensions(item)
                tile.put("widget_id", id(item.key)).put("bound", info != null).sizes(info?.let(grid::fit))
                byKey[key]?.let {
                    tile.put("provider_id", it.id).put("app", label(it.app)).put("title", label(it.title))
                }
            }
            tile
        }
        return overview(page, grid).put("tiles", JSONArray(tiles))
    }

    private fun list(page: Int, grid: WidgetGrid, catalog: List<WidgetChoice>, args: NativeWidgetRequest): JSONObject {
        val matches = catalog.filter { it.matches(args.query) }
        val taken = occupied(page)
        val start = args.offset.coerceAtMost(matches.size)
        val choices = matches.drop(start).take(20).map { choice ->
            val info = choice.info.dimensions(context)
            val free = planNativeWidget(grid, info, taken)
            JSONObject().put("provider_id", choice.id).put("app", label(choice.app)).put("title", label(choice.title))
                .put("configure", choice.info.configure != null).sizes(grid.fit(info)).put("fits", free != null)
                .putOpt("suggested", free?.json())
        }
        val next = start + choices.size
        return overview(page, grid).put("providers", JSONArray(choices)).put("total", matches.size)
            .putOpt("next_offset", next.takeIf { it < matches.size })
    }

    private fun preview(page: Int, grid: WidgetGrid, catalog: List<WidgetChoice>, args: NativeWidgetRequest, owner: String): JSONObject {
        val before = snapshot()
        val source = args.widget?.let { key ->
            val profile = personalProfile()
            requireNotNull(engine.layout.androidItems(Screen.MAIN).singleOrNull {
                it.profile == profile && id(it.key) == key && it.page in pages()
            }) { "Use widget_id from android_widgets inspect on the source page." }
        }
        val choice = if (source == null) requireNotNull(catalog.singleOrNull { it.id == args.provider }) {
            "Use provider_id from android_widgets list."
        } else null
        val dimensions = choice?.info?.dimensions(context) ?: requireNotNull(source?.let(host::dimensions)) {
            "Reconnect this Android widget in the launcher first."
        }
        val current = source?.let { requireNotNull(engine.layout.cell(it.key)) { "Open the source page first." } }
        val cell = requireNotNull(planNativeWidget(grid, dimensions, occupied(page, source?.key), current, args.x, args.y, args.w, args.h)) {
            "No valid free rectangle. Inspect the grid and provider bounds or omit optional coordinates and sizes."
        }
        val min = requireNotNull(grid.fit(dimensions)).minimum
        val size = cell.w to cell.h
        val target = source?.copy(page = page, size = size, minSize = min) ?: AndroidWidgetItem(
            "native:" + UUID.randomUUID(), requireNotNull(choice).provider, choice.profile, page, size, min,
        )
        require(target.valid()) { "Invalid widget or unsupported size." }
        val change = Change(before, grid, source, target, cell, dimensions, choice?.info?.configure != null,
            source != null && page != source.page && engine.itemsOn(source.page).size == 1)
        return report(plans.preview(owner, change))
    }

    private fun report(ticket: NativeWidgetTicket<Change>): JSONObject {
        val change = ticket.change
        val target = change.target
        val live = ticket.state == PlacementState.Placed && engine.layout.cell(target.key, Screen.MAIN) == change.cell &&
            engine.layout.androidItems(Screen.MAIN).any { it.key == target.key && it.page == target.page }
        return JSONObject().put("status", ticket.state.wire).put("plan", ticket.token)
            .put("operation", if (change.source == null) "add" else "move_or_resize")
            .put("page", target.page).putOpt("from_page", change.source?.page)
            .put("empties_source_page", change.emptiesPage)
            .put("cell", change.cell.json()).put("pixels", change.grid.tilePx(target.size).sizeJson())
            .put("configure", change.configure).put("in_layout", live)
            .putOpt("widget_id", id(target.key).takeIf { change.source != null || live })
    }

    private fun Change.current(): Boolean {
        if (engine.home.gridSnapshot() != before || engine.layout.screen != Screen.MAIN ||
            engine.layout.geometryForPage(target.page) != grid || target.page !in pages()) return false
        if (source == null) return target.key !in engine.androidWidgetKeys
        return source in engine.layout.androidItems(Screen.MAIN)
    }

    private fun place(change: Change): PlacementState {
        if (!change.current() || host.dimensions(change.target) != change.dimensions) return PlacementState.Stale
        val saved = engine.addAndroidWidget(change.target, change.cell, Screen.MAIN)
        return if (saved) PlacementState.Placed else PlacementState.Failed
    }

    private fun focusedActivity() = window?.takeIf { !it.isFinishing && !it.isDestroyed && it.hasWindowFocus() }

    suspend fun awaitChatWindow(owner: String, token: String, visible: () -> Boolean): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val ticket = plans.forForeground(owner, token)
            if (ticket.state != PlacementState.Preview) return@withContext true
            withTimeoutOrNull(WIDGET_FOREGROUND_WAIT_MS) {
                while (!visible() || focusedActivity() == null) delay(200)
                plans.find(owner, token) === ticket
            } == true
        }

    private suspend fun apply(ticket: NativeWidgetTicket<Change>, waitForSetup: Boolean): JSONObject {
        if (ticket.state != PlacementState.Preview) return report(ticket)
        engine.home.settle()
        if (ticket.state != PlacementState.Preview) return report(ticket)
        val activity = requireNotNull(focusedActivity()) {
            "Bring the launcher or chat to the foreground before applying a widget."
        }
        val change = ticket.change
        currentCoroutineContext().ensureActive()
        if (!plans.find(ticket.owner, ticket.token).start()) return report(ticket)
        try {
            when {
                !change.current() -> ticket.finish(PlacementState.Stale)
                change.source != null -> ticket.finish(place(change))
                else -> {
                    host.bindPlanned(activity, change.target) { result ->
                        val state = when (result) {
                            PlanBinding.Cancelled -> PlacementState.Cancelled
                            PlanBinding.Failed -> PlacementState.Failed
                            PlanBinding.Bound -> runCatching { place(change) }.getOrDefault(PlacementState.Failed)
                        }
                        ticket.finish(state)
                        state == PlacementState.Placed
                    }
                    if (!ticket.done.isCompleted) {
                        val handler = android.os.Handler(android.os.Looper.getMainLooper())
                        val timeout = Runnable { host.cancelPlanned(change.target.key) }
                        handler.postDelayed(timeout, 300_000L)
                        ticket.done.invokeOnCompletion { handler.removeCallbacks(timeout) }
                        if (waitForSetup) ticket.done.await() else withTimeoutOrNull(45_000L) { ticket.done.await() }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            host.cancelPlanned(change.target.key)
            ticket.finish(PlacementState.Cancelled)
            throw cancelled
        } catch (failure: Exception) {
            ticket.finish(PlacementState.Failed)
            throw failure
        }
        return report(ticket)
    }

    suspend fun execute(args: NativeWidgetRequest, owner: String, waitForSetup: Boolean = false): JSONObject =
        withContext(Dispatchers.Main.immediate) {
            if (args.plan != null) {
                val ticket = plans.find(owner, args.plan)
                return@withContext if (args.action == "status") report(ticket) else apply(ticket, waitForSetup)
            }
            engine.home.settle()
            val page = args.page ?: engine.activePage
            if (page !in pages() && args.action == "inspect" && args.page == null) {
                return@withContext JSONObject().put("grid_pages", JSONArray(pages())).put("active_grid", false)
            }
            val choices = withContext(Dispatchers.IO) { androidWidgetChoices(context, personalOnly = true) }
            require(args.page != null || page == engine.activePage) { "The active page changed. Inspect it again." }
            val grid = geometry(page)
            when (args.action) {
                "inspect" -> inspect(page, grid, choices)
                "list" -> list(page, grid, choices, args)
                else -> preview(page, grid, choices, args, owner)
            }
        }
}
