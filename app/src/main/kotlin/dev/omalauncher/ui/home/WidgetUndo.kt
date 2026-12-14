package dev.omalauncher.ui.home

import android.content.Context
import dev.omalauncher.system.readUpTo
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.CLASSIC_COLUMNS
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.TilePage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun retainedWidgetKeys(context: Context): Set<String>? =
    withContext(Dispatchers.IO) { retainedWidgetKeys(context.noBackupFilesDir) }

internal fun retainedWidgetKeys(root: File): Set<String>? = try {
    buildSet<String> {
        fun retain(layout: HomeLayout) {
            for (page in layout.pages) {
                if (page is TilePage) for (tile in page.tiles) if (tile is AndroidWidgetTile) add(tile.key)
            }
        }

        for (name in listOf("oml-previous-home.json.pending", "oml-previous-home.json")) {
            root.undoBytes(name, MAX_HOME_BACKUP)?.let { addAll(HomeBackup.retainedSlots(it)) }
        }
        root.undoBytes("oml-desktop/previous/inverse/tree/home/layout.toml", 1024 * 1024)?.let {
            val table = Toml.parse(it.decodeToString(throwOnInvalidSequence = true))
            require("page" in table)
            val decoded = HomeFile.decode(table, CLASSIC_COLUMNS)
            require(decoded.problems.isEmpty())
            retain(decoded.layout)
        }
    }
} catch (_: Exception) {
    null
}

private fun File.undoBytes(name: String, limit: Int): ByteArray? {
    var path = toPath()
    for (part in name.split('/')) {
        require(Files.isDirectory(path, NOFOLLOW_LINKS))
        path = path.resolve(part)
        if (Files.notExists(path, NOFOLLOW_LINKS)) return null
    }
    require(Files.isRegularFile(path, NOFOLLOW_LINKS))
    return Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readUpTo(limit + 1) }.also { require(it.size <= limit) }
}
