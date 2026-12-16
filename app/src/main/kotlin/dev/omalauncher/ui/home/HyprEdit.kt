package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.HyprArrangement
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprPresets
import dev.omalauncher.widgets.HyprStyle

internal data class HyprDraft(val scene: HyprLayout, val presets: HyprPresets) {
    fun save() = listOf(Toml.write(scene.encode()), presets.encode())

    fun store(name: String, layout: Boolean): HyprDraft {
        val key = name.trim()
        if (key.isEmpty()) return this
        return copy(presets = if (layout) {
            presets.copy(layouts = presets.layouts + (key to HyprArrangement.from(scene)))
        } else {
            presets.copy(styles = presets.styles + (key to scene.style))
        })
    }

    fun remove(name: String, layout: Boolean) = copy(
        presets = if (layout) presets.copy(layouts = presets.layouts - name) else presets.copy(styles = presets.styles - name),
    )

    fun load(name: String, layout: Boolean): HyprDraft {
        val next = if (layout) {
            presets.layouts[name]?.apply(scene)
        } else {
            presets.styles[name]?.let { scene.copy(style = it) }
        }
        return if (next != null) copy(scene = next) else this
    }

    companion object {
        fun restore(saved: List<String>) = HyprDraft(HyprLayout.decode(Toml.parse(saved[0])), HyprPresets.decode(saved[1]))
    }
}

internal class HyprEdit(initial: HyprDraft) {
    var draft by mutableStateOf(initial)
        private set
    private val undo = mutableStateListOf<HyprDraft>()
    private var sliding = false
    private var moved = false

    val canUndo get() = undo.isNotEmpty()

    fun drag(active: Boolean) {
        sliding = active
        moved = false
    }

    fun change(next: HyprDraft) {
        if (draft == next) return
        if (!sliding || !moved) {
            if (undo.size == 32) undo.removeAt(0)
            undo.add(draft)
        }
        moved = true
        draft = next
    }

    fun undo() {
        drag(false)
        if (undo.isNotEmpty()) draft = undo.removeAt(undo.lastIndex)
    }

    fun layout(value: HyprLayout) = change(draft.copy(scene = value))
    fun style(value: HyprStyle) = layout(draft.scene.copy(style = value))
}
