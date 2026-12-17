package dev.omalauncher.eta

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.ThemePalette

internal enum class EtaChatTheme { Light, Dark, System, Launcher, Owl, Amoled, Graphite }

internal data class EtaChatAppearance(val theme: EtaChatTheme = EtaChatTheme.Launcher, val monochrome: Boolean = false) {
    fun dark(systemDark: Boolean, launcherLight: Boolean = Palette.isLight) = when (theme) {
        EtaChatTheme.Light -> false
        EtaChatTheme.Dark, EtaChatTheme.Owl, EtaChatTheme.Amoled, EtaChatTheme.Graphite -> true
        EtaChatTheme.System -> systemDark
        EtaChatTheme.Launcher -> !launcherLight
    }
}

internal fun etaStoredAppearance(theme: String?, monochrome: Boolean): EtaChatAppearance =
    EtaChatAppearance(EtaChatTheme.entries.firstOrNull { it.name == theme } ?: EtaChatTheme.Amoled, monochrome)

internal fun Context.etaAppearancePreferences(): SharedPreferences =
    getSharedPreferences("eta-chat-appearance", Context.MODE_PRIVATE)

internal fun SharedPreferences.etaAppearance() = etaStoredAppearance(getString("theme", null), getBoolean("monochrome", false))

@Composable
internal fun rememberEtaAppearance(): EtaChatAppearance {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.etaAppearancePreferences() }
    var appearance by remember(prefs) { mutableStateOf(prefs.etaAppearance()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> appearance = prefs.etaAppearance() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        appearance = prefs.etaAppearance()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return appearance
}

internal object EtaShapes {
    val panel = RoundedCornerShape(24.dp)
    val control = RoundedCornerShape(16.dp)
    val row = RoundedCornerShape(14.dp)
}

internal class EtaUiColors(colors: EtaColorPalette, val monochrome: Boolean = false) {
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

private val etaOwlColors = EtaColorPalette(
    background = 0xff101011.toInt(),
    surface = 0xff1a1a1b.toInt(),
    raised = 0xff2a2a2b.toInt(),
    input = 0xff1c1c1d.toInt(),
    bubble = 0xff3d3d40.toInt(),
    text = 0xffeeeeef.toInt(),
    secondary = 0xffb5b5bb.toInt(),
    outline = 0xff333336.toInt(),
    accent = 0xffeeeeef.toInt(),
    onAccent = 0xff171718.toInt(),
    accentSoft = 0xff343238.toInt(),
    danger = 0xfff99096.toInt(),
    success = 0xff43c974.toInt(),
)

private val etaAmoledColors = EtaColorPalette(
    background = 0xff000000.toInt(),
    surface = 0xff181818.toInt(),
    raised = 0xff292929.toInt(),
    input = 0xff252525.toInt(),
    bubble = 0xff262626.toInt(),
    text = 0xfff5f5f5.toInt(),
    secondary = 0xffa8a8a8.toInt(),
    outline = 0xff393939.toInt(),
    accent = 0xffffffff.toInt(),
    onAccent = 0xff000000.toInt(),
    accentSoft = 0xff333333.toInt(),
    danger = 0xffffa6a6.toInt(),
    success = 0xffededed.toInt(),
)

private val etaGraphiteColors = etaAmoledColors.copy(
    background = 0xff18191b.toInt(),
    surface = 0xff222326.toInt(),
    raised = 0xff323337.toInt(),
    input = 0xff303135.toInt(),
    bubble = 0xff343539.toInt(),
    secondary = 0xffc2c3c6.toInt(),
    outline = 0xff434448.toInt(),
    accentSoft = 0xff3e3f43.toInt(),
)

internal fun etaThemePalette(appearance: EtaChatAppearance, systemDark: Boolean, launcher: ThemePalette?): EtaColorPalette =
    when (appearance.theme) {
        EtaChatTheme.Amoled -> etaAmoledColors.desaturate(appearance.monochrome)
        EtaChatTheme.Graphite -> etaGraphiteColors.desaturate(appearance.monochrome)
        else -> etaChatPalette(appearance.dark(systemDark, launcher?.isLight == true), appearance.monochrome,
            launcher.takeIf { appearance.theme == EtaChatTheme.Launcher }, owl = appearance.theme == EtaChatTheme.Owl)
    }

internal fun etaChatPalette(dark: Boolean, monochrome: Boolean, launcher: ThemePalette? = null, owl: Boolean = false): EtaColorPalette {
    val p = when {
        owl -> etaOwlColors
        launcher != null -> etaLauncherPalette(launcher)
        dark -> etaDarkColors
        else -> etaLightColors
    }
    return p.desaturate(monochrome)
}

private fun EtaColorPalette.desaturate(monochrome: Boolean): EtaColorPalette {
    if (!monochrome) return this
    fun grey(value: Int): Int {
        val n = ((value ushr 16 and 255) * 213 + (value ushr 8 and 255) * 715 + (value and 255) * 72 + 500) / 1000
        return (value and 0xff000000.toInt()) or (n shl 16) or (n shl 8) or n
    }
    return EtaColorPalette(grey(background), grey(surface), grey(raised), grey(input), grey(bubble), grey(text),
        grey(secondary), grey(outline), grey(accent), grey(onAccent), grey(accentSoft), grey(danger), grey(success))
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
    val input = lerp(palette.surface, ink, .09f).takeIf { etaContrast(it.toArgb(), bg.toArgb()) > 1.15 }
        ?: ink.copy(alpha = .15f).compositeOver(palette.surface)
    return EtaColorPalette(bg.toArgb(), palette.surface.toArgb(), lerp(palette.surface, ink, .08f).toArgb(),
        input.toArgb(), lerp(palette.surface, ink, .10f).toArgb(), ink.toArgb(), secondary.toArgb(), palette.border.toArgb(),
        accent.toArgb(), bg.toArgb(), lerp(bg, accent, .14f).toArgb(),
        (palette.named["bright_red"] ?: palette.red).readable(ink, bg).toArgb(), palette.green.readable(ink, bg).toArgb())
}

private val LocalEtaColors = staticCompositionLocalOf { EtaUiColors(etaLightColors) }

internal val etaUi: EtaUiColors
    @Composable @ReadOnlyComposable get() = LocalEtaColors.current

@Composable
internal fun EtaChatColors(appearance: EtaChatAppearance, systemDark: Boolean, content: @Composable () -> Unit) {
    val launcher = if (appearance.theme == EtaChatTheme.Launcher) Palette.current else null
    val palette = remember(appearance, systemDark, launcher) {
        EtaUiColors(etaThemePalette(appearance, systemDark, launcher), appearance.monochrome)
    }
    CompositionLocalProvider(LocalEtaColors provides palette, content = content)
}
