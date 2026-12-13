package dev.omalauncher.theme

import androidx.compose.runtime.Immutable

@Immutable
class IconOptions(name: String, area: String, automatic: String) {
    val scale = Setting.Count("icons.$name-scale", 100, 50..150, "$area icon size in percent (50 to 150), limited by the available space.")
    val labels = Setting.Choice("icons.$name-labels", "auto", listOf("auto", "on", "off"), "$area labels: auto $automatic, on shows labels where they fit, off hides them.")
    val shape = Setting.Choice("icons.$name-shape", "original", listOf("original", "rounded", "circle"), "$area icon background: original, rounded or circle.")
    val all: List<Setting<*>> = listOf(scale, labels, shape)

    fun reset(style: Style) = style.with(scale, scale.default).with(labels, labels.default).with(shape, shape.default)
}
