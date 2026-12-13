package dev.omalauncher.ui.settings

import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.system.Saver
import dev.omalauncher.system.SystemActions
import dev.omalauncher.system.registerNotExported
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import kotlinx.coroutines.launch

@Composable
internal fun SaverControl(saver: Saver, ticket: Int) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val battery = saver == Saver.BATTERY
    val title = stringResource(if (battery) R.string.power_battery else R.string.power_data)
    var state by remember { mutableStateOf<Boolean?>(null) }
    var requested by remember { mutableStateOf<Boolean?>(null) }
    var failure by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    if (battery) {
        DisposableEffect(context) {
            val receiver = context.registerNotExported(IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) {
                state = SystemActions.batterySaver(context)
                requested = null
                failure = null
            }
            state = SystemActions.batterySaver(context)
            onDispose { context.unregisterReceiver(receiver) }
        }
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy || SystemActions.rootTicket != ticket) return
        busy = true
        requested = null
        failure = null
        scope.launch {
            try {
                action()
            } finally {
                busy = false
            }
        }
    }

    val current = state
    Column(Modifier.card()) {
        ActionsRow(actions = {
            if (busy) {
                BasicText(stringResource(R.string.settings_checking), style = Mono)
            } else if (current != null) {
                BracketAction(stringResource(if (current) R.string.power_turn_off else R.string.power_turn_on), Palette.accent) {
                    if (!busy && state == current) requested = !current
                }
            }
        }) {
            Column {
                BasicText(title, style = Mono.copy(fontSize = TextSize.Item))
                if (current != null) {
                    val value = stringResource(if (current) R.string.style_on else R.string.style_off)
                    BasicText(
                        if (battery) value else stringResource(R.string.power_checked, value),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                } else if (battery) {
                    BasicText(stringResource(R.string.integration_missing), style = Mono.copy(color = Palette.muted))
                }
            }
        }
        if (!battery && !busy) {
            BracketAction(stringResource(R.string.power_check), Palette.accent) {
                runAction {
                    state = SystemActions.checkDataSaver(context, ticket)
                    if (state == null) failure = R.string.power_data_failed
                }
            }
        }
        failure?.let { BasicText(stringResource(it), style = Mono.copy(color = Palette.red)) }
    }

    requested?.let { target ->
        val message = when (saver) {
            Saver.BATTERY -> if (target) R.string.power_battery_enable else R.string.power_battery_disable
            Saver.DATA -> if (target) R.string.power_data_enable else R.string.power_data_disable
        }
        ConfirmDialog(
            title = title,
            message = stringResource(message),
            confirm = stringResource(if (target) R.string.power_turn_on else R.string.power_turn_off),
            confirmColor = Palette.accent,
            onDismiss = { requested = null },
        ) {
            if (requested != target) return@ConfirmDialog
            runAction {
                val change = SystemActions.changeSaver(context, ticket, saver, target) ?: return@runAction
                state = if (battery) SystemActions.batterySaver(context) else change.state
                if (!change.ok) {
                    failure = if (state == null) R.string.power_failed else R.string.integration_failed
                }
            }
        }
    }
}
