package dev.omalauncher.eta

import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

private fun editableWidgetName(name: String) =
    EtaOwlFiles.validName(name) && name !in EtaOwlFiles.LAUNCHER_SOURCES &&
        Charsets.UTF_8.newEncoder().canEncode(name) && name.none {
            it.category == CharCategory.FORMAT || it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR
        }

internal class EtaWorkshopInstalled private constructor(private val spec: WidgetSpec, val sha: String) {
    val fileName get() = spec.file.name
    val title get() = spec.name
    val page get() = spec.page

    fun read(menu: File): String {
        require(spec.file == File(menu, fileName))
        val source = EtaOwlFiles(menu, fileName).read(fileName)
        check(source.sha == sha && Files.getLastModifiedTime(spec.file.toPath(), NOFOLLOW_LINKS).toMillis() == spec.stamp) {
            "The widget changed. Select it again."
        }
        return source.text
    }

    companion object {
        fun from(spec: WidgetSpec, isOwn: (WidgetSpec) -> Boolean): EtaWorkshopInstalled? {
            val sha = spec.sourceSha ?: return null
            if (spec.kind != OwlKind.Widget || spec.program?.kind != OwlKind.Widget || spec.error != null ||
                !editableWidgetName(spec.file.name) || !isOwn(spec)) return null
            return EtaWorkshopInstalled(spec, sha)
        }
    }
}

internal data class EtaWorkshopOrigin(val fileName: String, val original: String) {
    init {
        require(editableWidgetName(fileName))
        require(original.isNotBlank() && original.toByteArray().size <= ETA_WORKSHOP_SOURCE_LIMIT &&
            original.trim(' ', '\n', '\r', '\t') == original.trim())
    }

    fun encode() = JSONObject().put("file", fileName).put("original", original)

    fun retainOriginal(history: List<EtaWorkshopRevision>, next: String): List<EtaWorkshopRevision> {
        val source = original.trim()
        val others = history.filterNot { it.source == source }
        val first = history.firstOrNull { it.source == source }
        if (next == source || first == null) return others.takeLast(ETA_WORKSHOP_REVISIONS)
        return listOf(first) + others.takeLast(ETA_WORKSHOP_REVISIONS - 1)
    }
}
