package dev.omalauncher.widgets

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

class KwgtPresetProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        val dir = context?.let(::presetDirectory) ?: throw FileNotFoundException("no KWGT preset directory")
        val name = name(uri) ?: throw FileNotFoundException("no such KWGT preset")
        return KwgtRevisions(dir).read(name, closeOnError = ParcelFileDescriptor::close) { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
            ?: throw FileNotFoundException("no such KWGT preset")
    }

    override fun getType(uri: Uri): String? = kwgtArchiveName(uri.pathSegments)?.let { "application/octet-stream" }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val file = file(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }

    private fun name(uri: Uri): String? = kwgtArchiveName(uri.pathSegments).takeIf { callingPackage == KwgtWidgets.PACKAGE }

    private fun file(uri: Uri): File? = name(uri)?.let { path -> context?.let { File(presetDirectory(it), path).takeIf(File::isFile) } }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("read only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("read only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("read only")
}

internal fun presetDirectory(context: Context) = File(context.noBackupFilesDir, "kwgt-presets")

private val kwgtPresetName = Regex("([1-9][0-9]{0,9})-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.kwgt")

internal fun kwgtArchiveOwner(name: String): Int? = kwgtPresetName.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()

internal fun kwgtArchiveName(parts: List<String>): String? {
    if (parts.firstOrNull() != "widgets") return null
    val name = parts.getOrNull(1)?.takeIf { kwgtArchiveOwner(it) != null } ?: return null
    return when (parts.size) {
        2 -> name
        3 -> name.takeIf { parts[2] == "preset.json" }
        4 -> name.takeIf { parts[2] in setOf("bitmaps", "fonts", "icons") && Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}").matches(parts[3]) }
        else -> null
    }
}
