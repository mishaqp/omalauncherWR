package dev.omalauncher.eta

import android.app.KeyguardManager
import android.os.Looper
import androidx.annotation.MainThread
import dev.omalauncher.Runtime
import dev.omalauncher.describe
import dev.omalauncher.widgets.*
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import org.json.JSONArray
import org.json.JSONObject

internal class EtaDeskPlan internal constructor(
    val before: JSONObject,
    val after: JSONObject,
    private val owner: Runtime,
    private val action: EtaDeskCommit,
) {
    fun commit(runtime: Runtime, reverse: Boolean): Boolean {
        require(owner === runtime) { "Wrong launcher session." }
        return action.run(reverse)
    }
}

internal class EtaDeskCommit(private val liveTerminal: () -> Boolean, private val change: (Boolean) -> Unit) {
    private var phase = 0

    fun run(reverse: Boolean): Boolean {
        require(if (reverse) phase == 1 else phase == 0) { "This workspace operation is no longer available." }
        if (reverse && liveTerminal()) return false
        phase = -1
        change(reverse)
        phase = if (reverse) 2 else 1
        return true
    }
}

internal class EtaDeskDraft(program: Program) {
    val name = program.name
    val kind = program.kind
    val size = program.size
    val minSize = program.minSize
    val terminal = program.terminal
    val browser = program.browser
}

internal data class DeskWidget(
    val page: Int,
    val override: Int?,
    val stamp: Long,
    val kind: OwlKind,
    val size: Pair<Int, Int>?,
    val minSize: Pair<Int, Int>,
    val available: Boolean,
    val terminal: Boolean = false,
    val browser: Boolean = false,
)

internal data class DeskState(
    val screen: Screen,
    val pageIds: Map<Int, String>,
    val apps: List<Shortcut>,
    val folders: List<FolderEntry>,
    val cells: Map<String, Cell>,
    val widgets: Map<String, DeskWidget>,
    val grid: Pair<Int, Int>?,
    val columns: Int,
) {
    val pages: List<Int>
        get() = (pageIds.keys + apps.filter { it.folder == null }.map { it.page } + folders.map { it.page } +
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
            val onGrid = shortcuts.onGrid()
            val folders = onGrid.filterIsInstance<Folder>()
            val apps = if (layout.screen == Screen.MAIN) shortcuts.items.toList() else
                onGrid.filterIsInstance<Shortcut>() + folders.flatMap { it.apps }
            return DeskState(
                layout.screen, layout.pageIds(), apps, folders.map { FolderEntry(it.key, it.page, it.name) }, layout.cellSnapshot(),
                engine.specs.filter { engine.onHome(it) || it.kind == OwlKind.App }.associate {
                    val file = it.file.name
                    file to DeskWidget(it.page, layout.page(file), it.stamp, it.kind, it.size, it.minSize,
                        engine.instance(it) != null && engine.missing[file].isNullOrEmpty(),
                        it.program?.terminal == true, it.program?.browser == true)
                },
                layout.grid, layout.columns,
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

    fun plan(runtime: Runtime, actions: JSONArray): EtaDeskPlan = plan(runtime, actions, emptyMap())

    fun plan(runtime: Runtime, actions: JSONArray, drafts: Map<String, EtaDeskDraft>): EtaDeskPlan {
        checkMain()
        val before = DeskState.capture(runtime)
        val change = DeskEdit(runtime, before, drafts.toMap())
        change.prepare(actions)
        val after = change.state
        val affected = change.affected
        var installed: DeskState? = null
        val action = EtaDeskCommit(change::hasLiveTerminal) { reverse ->
            require(runtime.context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != true) { "Unlock the device first." }
            val current = DeskState.capture(runtime)
            val expected = if (reverse) installed ?: error("No applied change.") else before
            require(current.matches(expected, if (reverse) emptySet() else change.pending)) {
                "The workspace changed. Review a new plan before continuing."
            }
            if (reverse) {
                change.install(current, before)
            } else {
                change.validate(current)
                change.install(current, after)
                installed = DeskState.capture(runtime)
            }
        }
        return EtaDeskPlan(before.describe(runtime, affected), after.describe(runtime, affected), runtime, action)
    }

    fun apply(runtime: Runtime, plan: EtaDeskPlan) {
        checkMain()
        plan.commit(runtime, false)
    }

    fun undo(runtime: Runtime, plan: EtaDeskPlan): Boolean {
        checkMain()
        return plan.commit(runtime, true)
    }
}

private fun DeskEdit.hasLiveTerminal(): Boolean = runtime.widgets.specs.any { spec ->
    spec.file.name in pending && spec.program?.terminal == true && runtime.widgets.instance(spec)?.hasLiveTerminal == true
}

private fun DeskEdit.install(current: DeskState, target: DeskState) {
    val engine = runtime.widgets
    val layout = engine.layout
    if (current.apps != target.apps || current.folders != target.folders) {
        require(current.screen == Screen.MAIN) { "Open the main screen first." }
        engine.shortcuts.replace(target.apps, target.folders)
    }
    if (current.pageIds != target.pageIds) layout.setPageIds(target.pageIds)
    for (name in placedWidgets) {
        val item = target.widgets[name] ?: initialPlacements.getValue(name)
        engine.placeOnPage(name, item.page)
        if (item.override == null) layout.clearPageOverride(name)
    }
    for (name in current.cells.keys - target.cells.keys) layout.clearCell(name)
    for ((key, cell) in target.cells) if (layout.cell(key) != cell) layout.set(key, cell)
    layout.save()
}
