package dev.omalauncher.ui.settings

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.androidwindow.AndroidMethod
import dev.omalauncher.androidwindow.AndroidStatus
import dev.omalauncher.androidwindow.AndroidWindowSettings
import dev.omalauncher.androidwindow.AndroidWindows
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.*

@StringRes
internal fun androidStatusLabel(status: AndroidStatus) = when (status) {
    AndroidStatus.Off -> R.string.style_off
    AndroidStatus.Idle -> R.string.hypr_android_idle
    AndroidStatus.Connecting -> R.string.hypr_android_connecting
    AndroidStatus.Root -> R.string.hypr_android_root
    AndroidStatus.Shizuku -> R.string.hypr_android_shizuku
    AndroidStatus.Failed -> R.string.files_failed
}

@Composable
internal fun AndroidWindowsScreen(windows: AndroidWindows, close: () -> Unit) {
    if (!windows.supported) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val title = stringResource(R.string.hypr_android_windows)
    val settings = windows.settings
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun apply(next: AndroidWindowSettings) {
        if (next == settings) return
        if (windows.active && settings.releasesWindow(next)) pending = { windows.update(next) }
        else windows.update(next)
    }
    OverlayPanel(title, close, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(
            Modifier.fillMaxWidth().testTag("android_windows_settings")
                .verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current),
        ) {
            ActionsRow(actions = {
                Row(Modifier.selectableGroup().frame(1.dp, Palette.border, radius = 12.dp)) {
                    for (on in listOf(false, true)) {
                        val selected = settings.enabled == on
                        Box(
                            Modifier.heightIn(min = 44.dp)
                                .background(if (selected) Palette.accent else Color.Transparent)
                                .testTag(if (on) "android_windows_enabled_1" else "android_windows_enabled_0")
                                .selectable(selected, role = Role.RadioButton) { apply(settings.copy(enabled = on)) }
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(stringResource(if (on) R.string.style_on else R.string.style_off),
                                style = Mono.copy(color = if (selected) Palette.background else Palette.foreground))
                        }
                    }
                }
            }) { BasicText(stringResource(R.string.hyprland_title), style = Mono) }
            Hint(R.string.hypr_android_info)
            val resources = LocalResources.current
            val auto = stringResource(R.string.style_pages_auto)
            val root = stringResource(R.string.hypr_android_root)
            val shizuku = stringResource(R.string.hypr_android_shizuku)
            Option(R.string.hypr_android_method, "method", settings.method, AndroidMethod.entries, {
                when (it) {
                    AndroidMethod.Auto -> auto
                    AndroidMethod.Root -> root
                    AndroidMethod.Shizuku -> shizuku
                }
            }) { apply(settings.copy(method = it)) }
            val status = windows.status
            ActionsRow(actions = {
                BasicText(
                    stringResource(androidStatusLabel(status)), Modifier.testTag("android_windows_status"),
                    style = Mono.copy(color = when (status) {
                        AndroidStatus.Root, AndroidStatus.Shizuku -> Palette.accent
                        AndroidStatus.Failed -> Palette.red
                        else -> Palette.muted
                    }),
                )
            }) { BasicText(stringResource(R.string.hypr_android_service), style = Mono) }
            windows.error?.let { code ->
                BasicText(code, Modifier.testTag("android_windows_error").padding(top = 6.dp),
                    style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
                when {
                    code.startsWith("ROOT_") -> Hint(R.string.hypr_android_root_hint)
                    code.startsWith("SHIZUKU_") -> Hint(R.string.hypr_android_shizuku_hint)
                    else -> Unit
                }
            }
            if (settings.enabled && status != AndroidStatus.Connecting) {
                BracketAction(stringResource(R.string.hypr_android_restart), Palette.accent,
                    Modifier.testTag("android_windows_restart").padding(vertical = 6.dp)) {
                    if (windows.active) pending = { windows.restart() } else windows.restart()
                }
            }
            Spacer(Modifier.padding(vertical = 10.dp).height(1.dp).fillMaxWidth().background(Palette.border))
            Option(R.string.hypr_android_scale, "scale", settings.scale, listOf(50, 60, 75, 85, 100),
                { resources.getString(R.string.hypr_android_percent, it) }) { apply(settings.copy(scale = it)) }
            Option(R.string.hypr_android_density, "density", settings.density, listOf(0) + (120..640 step 40),
                { if (it == 0) auto else resources.getString(R.string.hypr_android_dpi, it) }) { apply(settings.copy(density = it)) }
            if (Build.VERSION.SDK_INT >= 34) {
                Option(R.string.hypr_android_refresh, "refresh", settings.refresh, AndroidWindowSettings.rates,
                    { if (it == 0) auto else resources.getString(R.string.hypr_android_hz, it) }) { apply(settings.copy(refresh = it)) }
            }
            Hint(R.string.hypr_android_display_hint)
            if (settings != AndroidWindowSettings()) {
                BracketAction(stringResource(R.string.style_reset), Palette.accent,
                    Modifier.testTag("android_windows_reset").padding(vertical = 10.dp)) {
                    apply(AndroidWindowSettings())
                }
            }
        }
        pending?.let { action ->
            ConfirmDialog(title, stringResource(R.string.hypr_android_warning), stringResource(R.string.hypr_android_continue),
                onDismiss = { pending = null }) {
                pending = null
                action()
            }
        }
    }
}

@Composable
private fun Hint(@StringRes label: Int) {
    BasicText(stringResource(label), Modifier.padding(vertical = 6.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
}

@Composable
private fun <T> Option(
    @StringRes label: Int,
    tag: String,
    value: T,
    choices: List<T>,
    format: (T) -> String,
    pick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ActionsRow(
        Modifier.testTag("android_windows_$tag").clickable(role = Role.Button) { open = true }
            .padding(vertical = 6.dp),
        actions = {
            Box {
                Row(Modifier.frame(1.dp, Palette.border, radius = 10.dp).heightIn(min = 40.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(format(value), style = Mono.copy(color = Palette.accent))
                    Symbol(Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 8.dp))
                }
                if (open) ChoicePopup(choices, value, BelowAnchorEnd, { open = false }, pick, format, minWidth = 144.dp)
            }
        },
    ) { BasicText(stringResource(label), Modifier.padding(end = 8.dp), style = Mono) }
}
