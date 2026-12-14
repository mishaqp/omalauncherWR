package dev.omalauncher.widgets

import androidx.annotation.MainThread
import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.market.Shared
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private fun Shortcut.duplicate(page: Int, folder: String?) =
    copy(key = "copy:${UUID.randomUUID()}:${shortcutTarget(key)}", page = page, folder = folder)

internal fun HomeItem.pageCopy(page: Int, ownWidget: Boolean = false): HomeItem = when (this) {
    is Shortcut -> duplicate(page, null)
    is Folder -> {
        val key = "folder:${UUID.randomUUID()}"
        Folder(key, page, apps.map { it.duplicate(page, key) }, name)
    }
    is AndroidWidgetItem -> copy(key = "native:${UUID.randomUUID()}", page = page)
    is WidgetItem -> {
        val prefix = if (ownWidget && !spec.file.name.startsWith(Shared.FILE_PREFIX)) "" else Shared.FILE_PREFIX
        val file = File(spec.file.parentFile, "${prefix}copy-${UUID.randomUUID()}.owl")
        WidgetItem(WidgetSpec(file, spec.name, page, spec.order, spec.program, spec.error, spec.size, spec.minSize, -1, spec.kind))
    }
}

internal fun copyPositions(
    pages: Map<Int, List<HomeItem>>,
    copies: Map<String, HomeItem>,
    cell: (String) -> Cell?,
): Map<String, GridPosition>? {
    val result = mutableMapOf<String, GridPosition>()
    var count = pages.size
    var last = maxOf(0, pages.keys.maxOrNull() ?: 0)
    var first = minOf(1, pages.keys.minOrNull() ?: 1)
    for ((_, items) in pages.toSortedMap()) {
        val source = items.filter { it.key in copies }
        if (source.isEmpty()) continue
        if (++count > 128 || source.size > 512) return null
        val destination = if (source.any { it.isFace }) {
            if (source.size != 1 || first == Int.MIN_VALUE) return null
            --first
        } else {
            if (last == Int.MAX_VALUE) return null
            ++last
        }
        for (item in source) {
            val key = copies.getValue(item.key).key
            result[key] = GridPosition(destination, if (item.isFace) null else cell(item.key), false)
        }
    }
    return result.takeIf { it.size == copies.size }
}

@MainThread
internal suspend fun WidgetEngine.duplicatePage(page: Int, expected: List<HomeItem>, valid: () -> Boolean = { true }): Int? {
    val active = layout.screen
    fun current() = allLoaded && home.ready && home.errors.isEmpty() && layout.screen == active && itemsOn(page) == expected && valid()
    if (expected.isEmpty() || !current() || (expected.size > 1 && expected.any { it.isFace })) return null
    val added = expected.sumOf { if (it is Folder) it.apps.size else if (it is Shortcut) 1 else 0 }
    if (shortcuts.items.size + added > 2048) return null
    val copies = expected.associate { it.key to it.pageCopy(page, it is WidgetItem && isOwnWidget(it.spec)) }
    val widgets = expected.filterIsInstance<WidgetItem>().associate { it.spec to (copies.getValue(it.key) as WidgetItem).spec }
    val files = PageWidgetFiles(dir, widgets)
    home.settle()
    var published = false
    try {
        if (!withContext(Dispatchers.IO) { files.prepare() } || !current()) return null
        val screens = Screen.entries.filter { it == Screen.MAIN || it == active || layout.has(it) }
        val positions = screens.associateWith { screen ->
            copyPositions(itemsByPageOn(screen), copies) { layout.cell(it, screen) } ?: return null
        }
        val shown = positions.getValue(active)
        if (!publishCopies(files, shown)) return null
        published = true
        val icons = shortcuts.addCopies(copies.values, positions.getValue(Screen.MAIN))
        val native = copies.values.filterIsInstance<AndroidWidgetItem>()
        if (native.isNotEmpty()) layout.addAndroidCopies(native)
        layout.installGrid(layout.columnsOf(Screen.MAIN), positions, icons)
        return shown.values.first().page
    } finally {
        if (!published) withContext(Dispatchers.IO + NonCancellable) { files.discard() }
    }
}

internal class PageWidgetFiles(private val dir: File, val widgets: Map<WidgetSpec, WidgetSpec>) {
    private val staged = mutableMapOf<WidgetSpec, Path>()
    private val hashes = mutableMapOf<String, String>()

    fun prepare(): Boolean = attempt {
        for ((source, copy) in widgets) {
            if (!current(source) || copy.file.parentFile != dir || copy.file.extension != "owl") return@attempt false
            val bytes = Files.newInputStream(source.file.toPath(), NOFOLLOW_LINKS).use { it.readUpTo(MAX_BYTES + 1) }
            if (bytes.size > MAX_BYTES) return@attempt false
            hashes[source.file.name] = sha256Hex(bytes)
            val temp = Files.createTempFile(dir.toPath(), ".copy-", ".tmp")
            staged[source] = temp
            Files.write(temp, bytes, NOFOLLOW_LINKS)
        }
        true
    }

    private fun current(spec: WidgetSpec) = spec.file.parentFile == dir && spec.file.extension == "owl" &&
        Files.isRegularFile(spec.file.toPath(), NOFOLLOW_LINKS) && spec.file.lastModified() == spec.stamp

    fun install(compiled: Map<String, String>): Boolean {
        val published = mutableListOf<Path>()
        val success = attempt {
            if (staged.keys != widgets.keys || !widgets.keys.all(::current) ||
                hashes.any { (name, hash) -> compiled[name] != hash }) return@attempt false
            for ((source, copy) in widgets) {
                val path = staged.getValue(source)
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@attempt false
                published.add(Files.move(path, copy.file.toPath()))
            }
            true
        }
        if (!success) for (path in published) attempt { Files.deleteIfExists(path) }
        return success
    }

    fun discard() {
        for (path in staged.values) attempt { Files.deleteIfExists(path) }
    }

    private fun attempt(action: () -> Boolean) = try {
        action()
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
