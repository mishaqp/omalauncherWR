package dev.omalauncher.eta

import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.ui.Palette

internal class EtaUiColors(colors: EtaColorPalette) {
    val background = Color(colors.background)
    val surface = Color(colors.surface)
    val raised = Color(colors.raised)
    val input = Color(colors.input)
    val bubble = Color(colors.bubble)
    val text = Color(colors.text)
    val secondary = Color(colors.secondary)
    val outline = Color(colors.outline)
    val accent = Color(colors.accent)
    val onAccent = Color(colors.onAccent)
    val accentSoft = Color(colors.accentSoft)
    val danger = Color(colors.danger)
    val success = Color(colors.success)
    val scrim = Color.Black.copy(alpha = .64f)
}

private val etaStyle = derivedStateOf {
    val theme = Palette.current
    EtaUiColors(etaColorPalette(theme.background.toArgb(), theme.surface.toArgb(), theme.foreground.toArgb(),
        theme.muted.toArgb(), theme.border.toArgb(), theme.accent.toArgb(), theme.red.toArgb(), theme.green.toArgb()))
}

internal val etaUi get() = etaStyle.value
