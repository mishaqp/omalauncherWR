package dev.omalauncher.system

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.settings.SaverControl
import dev.omalauncher.widgets.runtime.SystemPanels
import java.util.Date
import kotlinx.coroutines.launch

internal fun AccessState.label() = when (this) {
    AccessState.MISSING -> R.string.integration_missing
    AccessState.AVAILABLE -> R.string.integration_available
    AccessState.REQUESTING -> R.string.integration_requesting
    AccessState.GRANTED -> R.string.integration_granted
    AccessState.DENIED -> R.string.integration_denied
    AccessState.ERROR -> R.string.integration_failed
}

private fun XposedStatus.label() = when (this) {
    XposedStatus.DISCONNECTED -> R.string.integration_no_service
    XposedStatus.UNSUPPORTED -> R.string.integration_unsupported
    XposedStatus.NO_SCOPE -> R.string.integration_no_scope
    XposedStatus.SCOPED -> R.string.integration_scoped
    XposedStatus.LOADED -> R.string.integration_loaded
    XposedStatus.STALE -> R.string.integration_stale
    XposedStatus.FAILED -> R.string.integration_failed
}

internal object SystemIntegration {
    val available = true

    fun install(context: Context) {
        runCatching { XposedBridge.install(context) }.onFailure { SystemActions.clockUnavailable() }
        SystemActions.install(context.applicationContext)
    }

    @Composable
    fun Panel(onDismiss: () -> Unit, onGestures: () -> Unit) {
        val context = LocalContext.current
        var refresh by remember { mutableIntStateOf(0) }
        var safe by remember { mutableStateOf(SystemSafety.disabled(context)) }
        val windows = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) }
        LifecycleResumeEffect(Unit) {
            refresh++
            onPauseOrDispose { }
        }
        LaunchedEffect(refresh, safe) {
            if (!safe) SystemActions.detect(context.applicationContext)
        }
        OverlayPanel(stringResource(R.string.integration_title), onDismiss, contentWidth = ReadingWidth) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Switch(Feature.SAFE, R.string.integration_safe_hint) { safe = it }
                if (!safe) {
                    Column(Modifier.card(onClick = onGestures)) {
                        Title(R.string.settings_gestures)
                        Hint(R.string.integration_gestures)
                    }
                    Switch(Feature.WINDOWS, if (windows) R.string.integration_windows_hint else R.string.integration_window_missing, windows)
                    ClockSettings(refresh)
                    AccessSettings()
                    SectionLabel(stringResource(R.string.integration_controls))
                    SystemActions.rootTicket?.let { ticket ->
                        key(ticket, refresh) {
                            SaverControl(Saver.BATTERY, ticket)
                            SaverControl(Saver.DATA, ticket)
                        }
                    }
                    val connected = SystemActions.selected != null
                    Switch(Feature.DIRECT, R.string.integration_direct_hint, connected)
                    RadioControls(refresh)
                    Switch(Feature.STOP, R.string.integration_stop_hint, connected)
                }
                if (SystemActions.clockFailed) {
                    BasicText(stringResource(R.string.integration_sync_failed), style = Mono.copy(color = Palette.red))
                }
                SectionLabel(stringResource(R.string.integration_diagnostics))
                BasicText(
                    stringResource(R.string.integration_device, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT),
                    style = Mono,
                )
                BracketAction(stringResource(R.string.home_refresh), Palette.accent) {
                    refresh++
                    if (SystemActions.clockFailed) SystemActions.syncClock()
                }
                ActivityLog()
            }
        }
    }
}

@Composable
private fun Title(label: Int) = BasicText(stringResource(label), style = Mono.copy(fontSize = TextSize.Item))

@Composable
private fun Hint(label: Int) = BasicText(stringResource(label), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

@Composable
private fun Switch(feature: Feature, hint: Int? = null, active: Boolean = true, changed: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    var value by remember(feature) { mutableStateOf(SystemOptions.read(context, feature)) }
    val editable = active || (value && (feature == Feature.BOLD || feature == Feature.DATE))
    Row(
        Modifier.toggleable(value = value && editable, enabled = editable, role = Role.Switch) {
            SystemActions.set(context.applicationContext, feature, it)
            value = it
            changed(it)
        }.card(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Title(feature.label)
            if (hint != null) Hint(hint)
        }
        val label = when {
            !editable -> R.string.integration_missing
            value -> R.string.style_on
            else -> R.string.style_off
        }
        BasicText(stringResource(label), style = Mono.copy(color = if (value && editable) Palette.accent else Palette.muted))
    }
}

@Composable
private fun ClockSettings(refresh: Int) {
    var state by remember { mutableStateOf(XposedStatus.DISCONNECTED) }
    val revision by XposedBridge.revision.collectAsState()
    LaunchedEffect(refresh, revision, SystemActions.requestingScope) { state = XposedBridge.status() }
    SectionLabel(stringResource(R.string.integration_clock))
    Column(Modifier.card()) {
        Title(R.string.integration_xposed)
        Hint(state.label())
        Hint(R.string.integration_scope)
        if (SystemActions.requestingScope) {
            Hint(R.string.integration_requesting)
        } else if (state == XposedStatus.NO_SCOPE) {
            BracketAction(stringResource(R.string.integration_request), Palette.accent) {
                SystemActions.requestClockScope()
            }
        }
    }
    val ready = state == XposedStatus.SCOPED || state == XposedStatus.LOADED || state == XposedStatus.STALE
    Switch(Feature.BOLD, active = ready)
    Switch(Feature.DATE, active = ready)
}

@Composable
private fun AccessSettings() {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf<Provider?>(null) }
    SectionLabel(stringResource(R.string.integration_access))
    for (provider in Provider.entries) {
        val state = if (provider == Provider.ROOT) SystemActions.root else SystemActions.shizuku
        val current = SystemActions.selected ?: SystemActions.pending
        Column(Modifier.card()) {
            Title(provider.label)
            Hint(state.label())
            if (provider == Provider.ROOT && current == null) Hint(R.string.power_root_hint)
            if (current == provider) {
                BracketAction(stringResource(R.string.integration_disconnect), Palette.red) { SystemActions.disconnect() }
            } else if (current == null && (provider == Provider.ROOT || state != AccessState.MISSING)) {
                BracketAction(stringResource(R.string.integration_request), Palette.accent) { confirm = provider }
            }
        }
    }
    confirm?.let { provider ->
        ConfirmDialog(
            title = stringResource(provider.label),
            message = stringResource(R.string.integration_warning),
            confirm = stringResource(R.string.integration_request),
            onDismiss = { confirm = null },
        ) {
            confirm = null
            SystemActions.request(context.applicationContext, provider)
        }
    }
}

@Composable
private fun RadioControls(refresh: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<Radio?>(null) }
    for (radio in Radio.entries) {
        var state by remember(refresh, radio) { mutableStateOf(radio.state(context)) }
        val current = state
        val change: () -> Unit = {
            if (current == null || !SystemActions.enabled(context, Feature.DIRECT)) {
                SystemPanels(context).open(radio.panel)
            } else if (busy == null) {
                busy = radio
                scope.launch {
                    try {
                        if (!SystemActions.change(context, radio, !current)) {
                            Toast.makeText(context, R.string.integration_failed, Toast.LENGTH_SHORT).show()
                            SystemPanels(context).open(radio.panel)
                        }
                    } finally {
                        state = radio.state(context)
                        busy = null
                    }
                }
            }
        }
        Row(Modifier.card(onClick = change.takeIf { busy == null }), horizontalArrangement = Arrangement.SpaceBetween) {
            Title(radio.label)
            if (busy == radio) BasicText("…", style = Mono)
            else if (current != null) Hint(if (current) R.string.style_on else R.string.style_off)
        }
    }
}

@Composable
private fun ActivityLog() {
    val events by SystemActions.events.collectAsState()
    val context = LocalContext.current
    val format = remember(context) { DateFormat.getTimeFormat(context) }
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Title(R.string.integration_log)
        if (events.isEmpty()) Hint(R.string.integration_empty)
        for (event in events) {
            val line = listOf(format.format(Date(event.time)), stringResource(event.label), stringResource(event.result))
            BasicText(line.joinToString(" · "), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        if (events.isNotEmpty()) {
            BracketAction(stringResource(R.string.integration_clear), Palette.accent) { SystemActions.events.value = emptyList() }
        }
    }
}
