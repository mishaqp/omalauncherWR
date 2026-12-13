package dev.omalauncher.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.runtime.SystemPanels

private val DrawerAction.label: Int
    get() = when (this) {
        DrawerAction.Light -> R.string.quick_flashlight
        DrawerAction.Wifi -> R.string.quick_wifi
        DrawerAction.Bluetooth -> R.string.quick_bluetooth
        DrawerAction.Volume -> R.string.quick_volume
        DrawerAction.Dnd -> R.string.quick_dnd
        DrawerAction.Dark -> R.string.quick_dark
        DrawerAction.Battery -> R.string.quick_battery
        DrawerAction.Display -> R.string.quick_display
        DrawerAction.Nfc -> R.string.quick_nfc
        DrawerAction.Location -> R.string.quick_location
        DrawerAction.Launcher -> R.string.quick_launcher
        DrawerAction.Notifications -> R.string.quick_notifications
    }

private fun Context.unavailable() = Toast.makeText(this, R.string.quick_unavailable, Toast.LENGTH_SHORT).show()

internal fun Context.copyCalculation(value: String) {
    val clipboard = getSystemService(ClipboardManager::class.java) ?: return unavailable()
    try {
        clipboard.setPrimaryClip(ClipData.newPlainText(null, value))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.quick_copied, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        unavailable()
    }
}

@Composable
internal fun QuickSearch(runtime: Runtime, state: LauncherState, query: String, result: String?, dismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val labels = remember(resources, LocalConfiguration.current) {
        DrawerAction.entries.associateWith { resources.getString(it.label) }
    }
    val matches = remember(query, labels, result) {
        if (result != null || query.length !in 2..64) emptyList()
        else DrawerAction.entries.filter { it.matches(query, labels.getValue(it)) }
    }
    if (matches.isEmpty() && result == null) return
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (result != null) {
            QuickButton("= " + result, stringResource(R.string.quick_copy)) { context.copyCalculation(result) }
        }
        for (action in matches) {
            QuickButton(labels.getValue(action)) {
                when (action) {
                    DrawerAction.Light -> runtime.widgets.toggleFlashlight { context.unavailable() }
                    DrawerAction.Launcher -> {
                        dismiss()
                        state.show()
                    }
                    else -> {
                        if (SystemPanels(context).tryOpen(requireNotNull(action.panel))) dismiss() else context.unavailable()
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickButton(label: String, action: String? = null, onClick: () -> Unit) {
    BasicText(
        label,
        Modifier.heightIn(min = 48.dp).clickable(onClickLabel = action, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp).frame(1.dp, Palette.border, Palette.surface, 13.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item),
        maxLines = 1,
    )
}
