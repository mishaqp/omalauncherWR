package dev.omalauncher.eta

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ThemePalette

internal enum class EtaChatTheme { Light, Dark, System, Launcher }

internal data class EtaChatAppearance(val theme: EtaChatTheme = EtaChatTheme.Launcher, val monochrome: Boolean = false) {
    fun dark(systemDark: Boolean, launcherLight: Boolean = Palette.isLight) = when (theme) {
        EtaChatTheme.Light -> false
        EtaChatTheme.Dark -> true
        EtaChatTheme.System -> systemDark
        EtaChatTheme.Launcher -> !launcherLight
    }
}

internal class EtaUiColors(colors: EtaColorPalette, val monochrome: Boolean = false, val font: FontFamily = FontFamily.Monospace) {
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
    val scrim = Color.Black.copy(alpha = .35f)
}

internal val etaLightColors = EtaColorPalette(
    background = 0xfff5f6f8.toInt(),
    surface = 0xffeef0f3.toInt(),
    raised = 0xffe6e8ed.toInt(),
    input = 0xffffffff.toInt(),
    bubble = 0xffe8eaf3.toInt(),
    text = 0xff151820.toInt(),
    secondary = 0xff526071.toInt(),
    outline = 0xffd9dce3.toInt(),
    accent = 0xff151820.toInt(),
    onAccent = 0xffffffff.toInt(),
    accentSoft = 0xffe9eaf6.toInt(),
    danger = 0xffaf2930.toInt(),
    success = 0xff166b4d.toInt(),
)

private val etaDarkColors = EtaColorPalette(
    background = 0xff101115.toInt(),
    surface = 0xff18191f.toInt(),
    raised = 0xff23242c.toInt(),
    input = 0xff1a1b22.toInt(),
    bubble = 0xff282638.toInt(),
    text = 0xfff2f1f7.toInt(),
    secondary = 0xffb7b6c4.toInt(),
    outline = 0xff414351.toInt(),
    accent = 0xffd0c3ff.toInt(),
    onAccent = 0xff241a40.toInt(),
    accentSoft = 0xff2e2942.toInt(),
    danger = 0xffffa4a8.toInt(),
    success = 0xff93dfb8.toInt(),
)

internal fun etaChatPalette(dark: Boolean, monochrome: Boolean, launcher: ThemePalette? = null): EtaColorPalette {
    val p = launcher?.let(::etaLauncherPalette) ?: if (dark) etaDarkColors else etaLightColors
    if (!monochrome) return p
    fun grey(value: Int): Int {
        val n = ((value ushr 16 and 255) * 213 + (value ushr 8 and 255) * 715 + (value and 255) * 72 + 500) / 1000
        return (value and 0xff000000.toInt()) or (n shl 16) or (n shl 8) or n
    }
    return EtaColorPalette(grey(p.background), grey(p.surface), grey(p.raised), grey(p.input), grey(p.bubble), grey(p.text),
        grey(p.secondary), grey(p.outline), grey(p.accent), grey(p.onAccent), grey(p.accentSoft), grey(p.danger), grey(p.success))
}

private fun etaLauncherPalette(palette: ThemePalette): EtaColorPalette {
    fun Color.readable(foreground: Color, background: Color): Color {
        val levels = listOf(luminance(), background.luminance()).sorted()
        return if ((levels[1] + .05f) / (levels[0] + .05f) >= 4.5f || this == foreground) this
        else lerp(this, foreground, .65f)
    }
    val bg = palette.background
    val ink = palette.foreground
    val secondary = palette.muted.readable(ink, bg).readable(ink, palette.surface)
    val accent = palette.accent.readable(ink, bg)
    return EtaColorPalette(bg.toArgb(), palette.surface.toArgb(), lerp(palette.surface, ink, .08f).toArgb(),
        bg.toArgb(), palette.surface.toArgb(), ink.toArgb(), secondary.toArgb(), palette.border.toArgb(),
        accent.toArgb(), bg.toArgb(), lerp(bg, accent, .14f).toArgb(),
        (palette.named["bright_red"] ?: palette.red).readable(ink, bg).toArgb(), palette.green.readable(ink, bg).toArgb())
}

private val LocalEtaColors = staticCompositionLocalOf { EtaUiColors(etaLightColors) }

internal val etaUi: EtaUiColors
    @Composable @ReadOnlyComposable get() = LocalEtaColors.current

@Composable
internal fun EtaChatColors(appearance: EtaChatAppearance, systemDark: Boolean, content: @Composable () -> Unit) {
    val dark = appearance.dark(systemDark)
    val launcher = Palette.current.takeIf { appearance.theme == EtaChatTheme.Launcher }
    val font = LauncherStyle.font
    val palette = remember(dark, appearance.monochrome, launcher, font) {
        EtaUiColors(etaChatPalette(dark, appearance.monochrome, launcher), appearance.monochrome, font)
    }
    CompositionLocalProvider(LocalEtaColors provides palette, content = content)
}
