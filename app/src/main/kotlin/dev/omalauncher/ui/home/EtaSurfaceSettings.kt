package dev.omalauncher.ui.home

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.eta.EtaText
import dev.omalauncher.eta.etaUi

internal enum class EtaEntry(val key: String, val label: Int, val default: Boolean = false) {
    Panel("bar", R.string.eta_surface_bar, true),
    Hold("hold", R.string.eta_surface_hold, true),
    Search("search", R.string.eta_surface_search, true),
    Floating("button", R.string.eta_surface_button),
    Edge("edge", R.string.eta_surface_edge),
    Quick("quick", R.string.eta_surface_quick),
    Mono("mono", R.string.eta_surface_mono),
}

internal fun Set<EtaEntry>.hasEntryPoint() = any { it != EtaEntry.Mono }

internal val LocalEtaEntries = staticCompositionLocalOf { EtaEntry.entries.filter { it.default }.toSet() }

private fun entries(prefs: SharedPreferences) = EtaEntry.entries.filter { prefs.getBoolean(it.key, it.default) }.toSet()

private fun Context.etaEntries() = getSharedPreferences("eta-surfaces", Context.MODE_PRIVATE)

internal fun Context.setEtaEntry(entry: EtaEntry, enabled: Boolean) {
    etaEntries().edit { putBoolean(entry.key, enabled) }
}

@Composable
internal fun rememberEtaEntries(runtime: Runtime): Set<EtaEntry> {
    val context = LocalContext.current.applicationContext
    val prefs = remember(runtime, context) { context.etaEntries() }
    var selected by remember(prefs) { mutableStateOf(entries(prefs)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> selected = entries(prefs) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        selected = entries(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return selected
}

@Composable
internal fun EtaSurfaceSettings(runtime: Runtime) {
    val selected = rememberEtaEntries(runtime)
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().testTag("eta_surface_settings")) {
        for (entry in EtaEntry.entries) key(entry) {
            val enabled = entry in selected
            Row(
                Modifier.fillMaxWidth().testTag("eta_surface_option_${entry.key}")
                    .toggleable(enabled, role = Role.Switch) { context.setEtaEntry(entry, it) }
                    .heightIn(min = 46.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EtaText(stringResource(entry.label), Modifier.weight(1f), size = 14)
                val position by animateDpAsState(if (enabled) 18.dp else 0.dp, tween(145), label = "eta switch")
                val track by animateColorAsState(if (enabled) etaUi.text else etaUi.raised, tween(145), label = "eta track")
                Box(Modifier.size(42.dp, 24.dp).background(track, CircleShape).padding(3.dp)) {
                    Box(Modifier.offset { IntOffset(position.roundToPx(), 0) }.size(18.dp)
                        .background(if (enabled) etaUi.background else etaUi.secondary, CircleShape))
                }
            }
        }
        EtaText(stringResource(R.string.eta_surface_detail), Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            size = 13, color = etaUi.secondary)
    }
}
