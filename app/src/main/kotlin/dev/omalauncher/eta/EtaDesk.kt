package dev.omalauncher.eta

import android.app.KeyguardManager
import android.os.Looper
import androidx.annotation.MainThread
import dev.omalauncher.DeskEdit
import dev.omalauncher.DeskGuest
import dev.omalauncher.DeskViewport
import dev.omalauncher.Runtime
import dev.omalauncher.describe
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.widgets.*
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import org.json.JSONArray
import org.json.JSONObject

internal class EtaDeskPlan internal constructor(
    val before: JSONObject,
    val after: JSONObject,
    val immediate: Boolean,
    val reversible: Boolean,
    private val change: (Runtime, Boolean) -> Unit,
) {
    private var phase = 0

    fun commit(runtime: Runtime, reverse: Boolean) {
        require(if (reverse) phase == 1 && reversible else phase == 0) { "This workspace operation is no longer available." }
        phase = -1
        change(runtime, reverse)
        phase = if (reverse) 2 else 1
    }
}

internal const val DESK_PRESETS = "hyprland.presets"

internal class EtaDeskDraft(program: Program) {
    val name = program.name
    val kind = program.kind
    val size = program.size
    val minSize = program.minSize
}

internal data class DeskWidget(
    val page: Int,
    val override: Int?,
    val stamp: Long,
    val kind: OwlKind,
    val size: Pair<Int, Int>?,
    val minSize: Pair<Int, Int>,
    val available: Boolean,
)

internal data class DeskAddress(val id: String, val slot: HyprWindow)

internal data class DeskState(
    val screen: Screen,
    val desktops: Map<Int, HyprLayout>,
    val apps: List<Shortcut>,
    val folders: List<FolderEntry>,
    val cells: Map<String, Cell>,
    val widgets: Map<String, DeskWidget>,
    val presets: HyprPresets,
    val guests: Map<DeskAddress, DeskGuest>,
    val grid: Pair<Int, Int>?,
    val columns: Int,
    val geometry: DeskViewport? = null,
) {
    val pages: List<Int>
        get() = (desktops.keys + apps.filter { it.folder == null }.map { it.page } + folders.map { it.page } +
            widgets.values.filter { it.kind == OwlKind.Widget || it.kind == OwlKind.Face }.map { it.page }).sorted().ifEmpty { listOf(1) }

    fun matches(expected: DeskState, pending: Set<String>): Boolean {
        val normalized = if (pending.isEmpty()) this else copy(widgets = widgets - pending, cells = cells - pending)
        return normalized == expected
    }

    companion object {
        fun capture(runtime: Runtime): DeskState {
            val engine = runtime.widgets
            val layout = engine.layout
            require(engine.loaded) { "The launcher is still loading." }
            val shortcuts = engine.shortcuts
            val folders = shortcuts.onGrid().filterIsInstance<Folder>().map { FolderEntry(it.key, it.page, it.name) }
            val apps = if (layout.screen == Screen.MAIN) shortcuts.items.toList() else shortcuts.onGrid().filterIsInstance<Shortcut>()
            val guests = buildMap {
                for (tile in runtime.androidWindows.tiles) put(DeskAddress(tile.pageId, tile.kind), DeskGuest(android = tile, returning = tile.returning))
                runtime.wm.tile?.let { put(DeskAddress(it.pageId, it.kind), DeskGuest(linux = it)) }
            }
            val metrics = runtime.context.resources.displayMetrics
            return DeskState(
                layout.screen, layout.desks(), apps, folders, layout.cellSnapshot(),
                engine.specs.filter { engine.onHome(it) || it.kind == OwlKind.App }.associate {
                    val file = it.file.name
                    file to DeskWidget(it.page, layout.page(file), it.stamp, it.kind, it.size, it.minSize,
                        engine.instance(it) != null && engine.missing[file].isNullOrEmpty())
                },
                HyprPresets.decode(LauncherData.prefs(runtime.context).getString(DESK_PRESETS, null).orEmpty()),
                guests, layout.grid, layout.columns,
                DeskViewport(metrics.widthPixels, metrics.heightPixels, metrics.density, runtime.context.resources.configuration.fontScale),
            )
        }
    }
}

@MainThread
internal object EtaDesk {
    private fun checkMain() = require(Looper.getMainLooper() == Looper.myLooper()) { "Workspace changes run on the main thread." }

    fun read(runtime: Runtime, page: Int? = null): JSONObject {
        checkMain()
        val state = DeskState.capture(runtime)
        if (page != null) require(page in state.pages) { "No such page." }
        return state.describe(runtime, page?.let { setOf(it) } ?: state.pages.toSet(), measured = true)
    }

    fun plan(runtime: Runtime, actions: JSONArray): EtaDeskPlan = plan(runtime, actions, emptySet())

    fun plan(runtime: Runtime, actions: JSONArray, file: String, draft: EtaDeskDraft): EtaDeskPlan =
        plan(runtime, actions, setOf(file), draft)

    fun plan(runtime: Runtime, actions: JSONArray, pendingWidgets: Set<String>, draft: EtaDeskDraft? = null): EtaDeskPlan {
        checkMain()
        val before = DeskState.capture(runtime)
        val change = DeskEdit(runtime, before, pendingWidgets.toSet(), draft)
        change.prepare(actions)
        val after = change.state
        val affected = change.affected
        val needsConfirmation = !change.simple || pendingWidgets.isNotEmpty()
        var installed: DeskState? = null
        return EtaDeskPlan(
            before.describe(runtime, affected), after.describe(runtime, affected), !needsConfirmation, change.command == null,
        ) { owner, reverse ->
            require(owner === runtime) { "Wrong launcher session." }
            require(runtime.context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != true) { "Unlock the device first." }
            val current = DeskState.capture(runtime)
            val expected = if (reverse) installed ?: error("No applied change.") else before
            require(current.matches(expected, if (reverse) emptySet() else change.pending)) {
                "The workspace changed. Review a new plan before continuing."
            }
            if (reverse) {
                change.install(current, before, reverse = true)
            } else {
                change.validate(current)
                change.install(current, after, reverse = false)
                installed = DeskState.capture(runtime)
            }
        }
    }

    fun apply(runtime: Runtime, plan: EtaDeskPlan) {
        checkMain()
        plan.commit(runtime, false)
    }

    fun undo(runtime: Runtime, plan: EtaDeskPlan) {
        checkMain()
        plan.commit(runtime, true)
    }
}

internal data class DeskTransfer(val from: DeskAddress, val to: DeskAddress)

internal fun DeskEdit.install(current: DeskState, target: DeskState, reverse: Boolean) {
    val engine = runtime.widgets
    val layout = engine.layout
    command?.let { return it() }
    fun placeWidgets() {
        for (name in placedWidgets) {
            val item = target.widgets[name] ?: initialPlacements[name] ?: continue
            engine.placeOnPage(name, item.page)
            if (item.override == null) layout.clearPageOverride(name)
        }
    }
    transfer?.let { move ->
        if (!reverse) {
            require(engine.transferWindow(move.from.id, move.from.slot, move.to.id)) { "Window transfer was declined." }
        } else {
            val guest = current.guests[move.to]
            require(move.from !in current.guests) { "The original slot is occupied." }
            guest?.android?.let { require(runtime.androidWindows.transfer(it, move.from.id, move.from.slot)) { "Android window is busy." } }
            guest?.linux?.let { require(runtime.wm.transfer(it, move.from.id, move.from.slot)) { "Linux window is busy." } }
            val spec = current.desktops.values.first { it.id == move.to.id }.spec(move.to.slot)
            if (spec.content == TileContent.Terminal) runtime.windowSessions.blur(spec.sessionKey)
            layout.setDesks(target.desktops)
        }
        placeWidgets()
        return
    }
    if (reverse) {
        for (scene in current.desktops.values) for (slot in scene.order) {
            val tile = scene.spec(slot)
            if (tile.content == TileContent.Terminal && !target.desktops.values.keepsSession(tile.sessionKey, TileContent.Terminal)) {
                require(!runtime.windowSessions.isLive(tile.sessionKey)) { "Close the new terminal before undo." }
            }
        }
    }
    require(engine.displacedAndroid(target.desktops, current.screen).isEmpty()) { "Move the live guest before changing its slot." }
    runtime.wm.tile?.let { owner ->
        val old = current.desktops.values.firstOrNull { it.id == owner.pageId }
        require(old == null || target.desktops.values.any { it.acceptsGuest(old, owner.kind) }) { "Move the Linux window first." }
    }
    if (current.apps != target.apps || current.folders != target.folders) {
        require(current.screen == Screen.MAIN) { "Open the main screen first." }
        engine.shortcuts.replace(target.apps, target.folders)
    }
    if (current.desktops != target.desktops) engine.replaceDesks(target.desktops)
    placeWidgets()
    if (current.cells != target.cells || placedWidgets.isNotEmpty()) {
        for (name in current.cells.keys - target.cells.keys) layout.clearCell(name)
        for ((key, cell) in target.cells) if (current.cells[key] != cell) layout.set(key, cell)
        layout.save()
    }
    if (target.presets != current.presets) {
        LauncherData.prefs(runtime.context).edit().putString(DESK_PRESETS, target.presets.encode()).apply()
    }
}
