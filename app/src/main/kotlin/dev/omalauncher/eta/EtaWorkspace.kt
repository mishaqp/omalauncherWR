package dev.omalauncher.eta

import dev.omalauncher.linux.Proot
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.widgets.WidgetEngine

internal enum class EtaWorkspaceCheck { Ready, Invalid, Missing, Unavailable }

internal object EtaWorkspace {
    const val HOME = Proot.GUEST_HOME
    const val WIDGETS = "$HOME/${WidgetEngine.GUEST_DIR}"
    const val STYLE = "$HOME/${StyleStore.GUEST_DIR}"
    const val MAX_BYTES = 1024

    fun valid(path: String): Boolean = path.startsWith('/') && path.length <= MAX_BYTES &&
        path.none(Char::isISOControl) && Charsets.UTF_8.newEncoder().canEncode(path) && path.toByteArray().size <= MAX_BYTES

    fun cwd(selected: String?, requested: String?): String? {
        val path = when {
            requested == null -> selected
            requested.startsWith('/') -> requested
            else -> {
                require(selected != null && valid(selected) && requested.isNotEmpty()) { "A relative cwd needs a selected Arch folder." }
                selected.trimEnd('/') + "/" + requested
            }
        }
        require(path == null || valid(path)) { "Use a valid absolute path inside Arch." }
        return path
    }
}
