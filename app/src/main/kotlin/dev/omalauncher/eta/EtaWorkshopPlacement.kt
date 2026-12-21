package dev.omalauncher.eta

import android.app.KeyguardManager
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.isFacePage
import dev.omalauncher.widgets.lang.OwlKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun DeskState.etaWorkshopCells(
    name: String, size: Pair<Int, Int>?, minimum: Pair<Int, Int>,
): Map<Int, Cell?> {
    val grid = grid ?: return emptyMap()
    val (width, height) = grid
    fun Cell.fits() = w in 1..width && h in 1..height && x in 0..width - w && y in 0..height - h
    val faces = widgets.values.filter { it.kind == OwlKind.Face }.map { it.page }.toSet()
    return pages.filterNot { isFacePage(it) || it in faces }.associateWith { page ->
        val occupied = mutableListOf<Cell>()
        fun add(key: String, shortcut: Boolean): Boolean {
            val saved = cells[key] ?: return false
            val cell = if (shortcut) saved.copy(w = 1, h = 1) else saved
            if (!cell.fits()) return false
            occupied += cell
            return true
        }
        for (item in apps) if (item.page == page && item.folder == null && !add(item.key, true)) return@associateWith null
        for (item in folders) if (item.page == page && !add(item.key, true)) return@associateWith null
        for ((key, widget) in widgets) {
            if (key != name && widget.page == page && widget.kind == OwlKind.Widget && !add(key, false)) return@associateWith null
        }
        val previous = cells[name]?.takeIf { widgets[name]?.page == page }
        if (previous != null && previous.fits() && previous.w >= minimum.first && previous.h >= minimum.second &&
            occupied.none(previous::overlaps)) {
            return@associateWith previous
        }
        try {
            deskSpace(occupied, grid, size ?: (width / 2 to 3), minimum)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

internal fun DeskState.etaWorkshopTarget(
    before: DeskState, name: String, stamp: Long, page: Int, cell: Cell,
): DeskState {
    val widget = widgets[name]
    check(widget != null && widget.kind == OwlKind.Widget && widget.available && widget.stamp == stamp) {
        "OML could not load the reviewed widget."
    }
    check(widget.override == before.widgets[name]?.override && (widget.override == null || widget.page == widget.override) &&
        this == before.copy(widgets = before.widgets + (name to widget)) &&
        before.etaWorkshopCells(name, widget.size, widget.minSize)[page] == cell) {
        "The home layout changed. Reopen the preview to choose a page."
    }
    return copy(widgets = widgets + (name to widget.copy(page = page, override = page)),
        cells = cells + (name to cell)).retainPages(before.pages)
}

internal class EtaWorkshopPlacement(
    private val runtime: Runtime,
    private val before: DeskState,
    private val name: String,
    private val sha: String,
    val page: Int,
    val cell: Cell,
) {
    private val engine get() = runtime.widgets

    private suspend fun current(installed: EtaWorkshopPublish? = null): DeskState {
        engine.home.settle()
        if (installed != null) withContext(Dispatchers.IO) { installed.requireCurrent() }
        check(runtime.context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != true) {
            runtime.context.getString(R.string.eta_ws_denied)
        }
        check(engine.layout.previousCache == null) { runtime.context.getString(R.string.eta_ws_stale) }
        return DeskState.capture(runtime)
    }

    private fun place(target: DeskState) {
        val layout = engine.layout
        try {
            layout.set(name, cell)
            engine.placeOnPage(name, page)
            layout.setPageIds(target.pageIds)
        } catch (failure: Exception) {
            runCatching {
                val old = before.widgets[name]
                before.cells[name]?.let { layout.set(name, it) } ?: layout.clearCell(name)
                if (old != null) engine.placeOnPage(name, old.page)
                if (old?.override == null) layout.clearPageOverride(name)
                layout.setPageIds(before.pageIds)
                layout.save()
            }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private suspend fun awaitVersion(stamp: Long, present: Boolean) = withTimeoutOrNull(12_000) {
        snapshotFlow { engine.specs.any { it.file.name == name && it.stamp == stamp } == present }.first { it }
    } == true

    suspend fun publish(
        files: EtaWorkshopFiles, stored: EtaWorkshopProject, reviewedSha: String,
    ): EtaWorkshopProject = withContext(Dispatchers.Main.immediate) {
        require(stored.kind == EtaWorkshopKind.Widget && stored.fileName == name && sha == reviewedSha)
        check(current() == before && (name in before.widgets) == (stored.publishedSha != null)) {
            runtime.context.getString(R.string.eta_ws_stale)
        }
        if (stored.installed != null) {
            val spec = engine.specs.singleOrNull { it.file.name == name }
            check(spec != null && EtaWorkshopInstalled.from(spec, engine::isOwnWidget)?.sha == stored.publishedSha) {
                runtime.context.getString(R.string.eta_ws_stale)
            }
        }
        engine.stagePlacement(name) {
            var pending: EtaWorkshopPublish? = null
            try {
                val installed = withContext(Dispatchers.IO) {
                    files.publishReversible(stored, reviewedSha).also { pending = it }
                }
                check(awaitVersion(installed.stamp, present = true)) { runtime.context.getString(R.string.eta_ws_stale) }
                check(engine.specs.singleOrNull { it.file.name == name }?.sourceSha == reviewedSha) {
                    runtime.context.getString(R.string.eta_ws_stale)
                }
                val loaded = current(installed)
                val target = try {
                    loaded.etaWorkshopTarget(before, name, installed.stamp, page, cell)
                } catch (error: IllegalStateException) {
                    throw IllegalStateException(runtime.context.getString(R.string.eta_ws_stale), error)
                }
                place(target)
                installed.project
            } catch (failure: Exception) {
                pending?.let { installed ->
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) { installed.rollback() }
                        check(awaitVersion(installed.stamp, present = false)) { runtime.context.getString(R.string.eta_ws_stale) }
                    }
                }
                throw failure
            }
        }
    }
}
