package dev.omalauncher.widgets

import dev.omalauncher.Runtime
import dev.omalauncher.system.readUpTo
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun PageDesign.showPanelWidget(slot: PanelKind) = when (slot) {
    PanelKind.NOW -> copy(panels = "separate", now = true)
    PanelKind.DOCK -> copy(panels = "separate", dock = true)
    PanelKind.COMBINED -> copy(panels = "combined", now = true, dock = true)
}

internal fun WidgetSpec.canCopyToPanel() = kind == OwlKind.Widget && program != null && program.panelWidgetError() == null

internal fun WidgetSpec.isPanelCopy() = kind == OwlKind.Strip && program?.kind == OwlKind.Widget && homePanelKind(file.name) != null

internal suspend fun Runtime.copyToPanel(
    page: Int, slot: PanelKind, spec: WidgetSpec, checkSource: (String) -> Unit = {}, valid: () -> Boolean,
): Boolean {
    val hash = widgets.compiledHash(spec) ?: return false
    val base = style.style
    if (!base[Style.CUSTOM_BARS]) return false
    val next = base.withPageDesign(page, base.pageDesign(page).showPanelWidget(slot))
    val saved = installPanelWidget(widgets.dir, page, slot, spec, hash, checkSource) {
        valid() && style.style == base && widgets.compiledHash(spec) == hash &&
            widgets.specs.none { it.file.name == slot.file(page) }
    }
    if (saved) style.update { next }
    return saved
}

internal suspend fun installPanelWidget(
    dir: File, page: Int, slot: PanelKind, spec: WidgetSpec, hash: String,
    checkSource: (String) -> Unit = {}, valid: () -> Boolean,
): Boolean {
    if (page <= 0 || !spec.canCopyToPanel() || spec.file.parentFile != dir) return false
    val target = dir.toPath().resolve(slot.file(page))
    val source = spec.file.toPath()
    var staged: java.nio.file.Path? = null
    try {
        withContext(Dispatchers.IO) {
            require(Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) && Files.isRegularFile(source, NOFOLLOW_LINKS))
            val limit = 8 * 1024 * 1024
            val bytes = Files.newInputStream(source, NOFOLLOW_LINKS).use { it.readUpTo(limit + 1) }
            require(bytes.size <= limit && sha256Hex(bytes) == hash)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            checkSource(text)
            val header = if (text.startsWith(PANEL_WIDGET_HEADER)) byteArrayOf() else PANEL_WIDGET_HEADER.encodeToByteArray()
            require(bytes.size + header.size <= limit)
            val temp = Files.createTempFile(dir.toPath(), ".panel-", ".tmp")
            staged = temp
            Files.newOutputStream(temp, NOFOLLOW_LINKS).use {
                it.write(header)
                it.write(bytes)
            }
        }
        if (!valid() || spec.file.lastModified() != spec.stamp || !Files.isRegularFile(source, NOFOLLOW_LINKS)) return false
        Files.createLink(target, requireNotNull(staged))
        return true
    } finally {
        staged?.let { Files.deleteIfExists(it) }
    }
}
