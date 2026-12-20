package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.SettingsPage
import dev.omalauncher.linux.LinuxState

internal enum class EtaArchHelp { Start, Wait, Settings, Ready }

internal fun etaArchHelp(state: LinuxState, running: Boolean, stopped: Boolean) = when (state) {
    LinuxState.Installed -> when {
        stopped -> EtaArchHelp.Start
        running -> EtaArchHelp.Ready
        else -> EtaArchHelp.Wait
    }
    LinuxState.NotInstalled, is LinuxState.Failed -> EtaArchHelp.Settings
    LinuxState.Checking, is LinuxState.Installing, LinuxState.Removing -> EtaArchHelp.Wait
}

internal enum class EtaAccountHelp { Configure, Check, SignIn }

internal fun etaAccountHelp(config: EtaConfig?, httpStatus: Int?, reconnect: Boolean): EtaAccountHelp? = when {
    config == null || config.model.isBlank() -> EtaAccountHelp.Configure
    reconnect || config.provider == EtaProviderId.CODEX &&
        (config.codex == null || config.codex.accessToken.isBlank() || httpStatus == 401) -> EtaAccountHelp.SignIn
    config.provider != EtaProviderId.CODEX && config.provider != EtaProviderId.CUSTOM && config.apiKey.isBlank() -> EtaAccountHelp.Configure
    httpStatus == 401 || httpStatus == 403 -> EtaAccountHelp.Check
    else -> null
}

@Composable
internal fun EtaFailureHelp(model: EtaChatModel, notice: Int, onAccount: () -> Unit, onAgent: () -> Unit, onAccess: () -> Unit) {
    if (model.running || model.readFailed || model.signingIn) return
    var open by remember(model, notice) { mutableStateOf(false) }
    EtaPill(stringResource(R.string.eta_triage_why), selected = open) { open = !open }
    if (!open) return

    val runtime = model.runtime
    val cli = model.consoleAgent
    val state by runtime.bootstrap.state.collectAsState()
    val arch = etaArchHelp(state, model.archAvailable, runtime.linuxStopped)
    val reportedMissing = notice == R.string.eta_console_missing
    val configuredCli = cli != null && !reportedMissing && runtime.agents.installed.any { it.bin == cli.bin }
    val config = model.config
    val account = etaAccountHelp(config, model.httpStatus, notice == R.string.eta_chat_codex_reconnect_notice)
    val grant = EtaAccessGrant(model.accessMode, model.accessScope)
    val denied = cli != null && (!grant.validScope || !grant.mode.supportedBy(cli, model.androidAccessSupported))
    val lines = buildList {
        if (model.waitingForNetwork) add(stringResource(R.string.eta_personal_offline))
        if (cli == null) {
            add(when (account) {
                EtaAccountHelp.Configure -> stringResource(R.string.eta_chat_provider_not_configured)
                EtaAccountHelp.Check -> stringResource(R.string.eta_triage_account)
                EtaAccountHelp.SignIn -> stringResource(R.string.eta_chat_codex_reconnect_notice)
                null -> config?.provider?.label.orEmpty()
            })
            if (model.apiRootEnabled) add(stringResource(R.string.eta_access_android))
        } else {
            add(when {
                configuredCli -> cli.label + " · " + stringResource(R.string.store_installed)
                reportedMissing -> stringResource(R.string.eta_console_missing)
                else -> cli.label
            })
            if (denied && notice != R.string.eta_access_blocked) add(stringResource(R.string.eta_access_blocked))
        }
        add(stringResource(when (arch) {
            EtaArchHelp.Start -> if (cli != null) R.string.eta_console_linux_stopped else R.string.eta_chat_arch_disconnected
            EtaArchHelp.Settings -> R.string.eta_chat_arch_disconnected
            EtaArchHelp.Ready -> R.string.eta_chat_arch_connected
            EtaArchHelp.Wait -> R.string.eta_chat_arch_connecting
        }))
    }
    EtaText(lines.joinToString(" · "), size = 13, color = etaUi.secondary)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (arch == EtaArchHelp.Start) {
            EtaPill(stringResource(R.string.eta_triage_start_arch), primary = cli != null) {
                if (runtime.bootstrap.isInstalled && runtime.linuxStopped) runtime.startLinux()
            }
        } else if (arch == EtaArchHelp.Settings) {
            EtaPill(stringResource(R.string.settings_linux)) { runtime.openSettings(SettingsPage.Linux) }
        }
        if (cli == null) {
            EtaPill(stringResource(R.string.eta_chat_settings), model.canChooseOptions, primary = account != null, onClick = onAccount)
        } else if (arch == EtaArchHelp.Ready) {
            if (!configuredCli) {
                EtaPill(stringResource(R.string.settings_agents)) { runtime.openSettings(SettingsPage.Agents) }
            }
            if (model.canOpenConsoleTerminal && !reportedMissing) {
                EtaPill(stringResource(R.string.eta_console_open_terminal), primary = notice == R.string.eta_console_sign_in_required,
                    onClick = model::openConsoleTerminal)
            }
        }
        EtaPill(stringResource(R.string.eta_chat_access_short), model.canChooseOptions, primary = denied, onClick = onAccess)
        EtaPill(stringResource(R.string.eta_control_models), model.canChooseOptions, onClick = onAgent)
    }
}
