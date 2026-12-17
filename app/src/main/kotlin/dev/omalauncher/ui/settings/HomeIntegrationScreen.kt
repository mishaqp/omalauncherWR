package dev.omalauncher.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.apps.HomeIntegration
import dev.omalauncher.apps.QuickstepResult
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame

@Composable
internal fun HomeIntegrationScreen(integration: HomeIntegration, close: () -> Unit) {
    val chooseHome = rememberHomeChoice { integration.refresh() }
    LifecycleResumeEffect(integration) {
        integration.refresh()
        onPauseOrDispose {}
    }
    val enabled = integration.enabled
    val isHome = integration.isHome
    OverlayPanel(stringResource(R.string.home_integration_title), close, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(
            Modifier.fillMaxWidth().testTag("home_integration").verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val hint = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
            ActionsRow(
                Modifier.testTag("home_integration_toggle")
                    .frame(1.dp, Palette.border, Palette.surface, 12.dp)
                    .toggleable(enabled, role = Role.Switch) { integration.enabled = it }
                    .padding(12.dp),
                actions = {
                    BasicText(
                        stringResource(if (enabled) R.string.style_on else R.string.style_off),
                        Modifier.clearAndSetSemantics {}
                            .frame(
                                1.dp,
                                if (enabled) Palette.accent else Palette.border,
                                if (enabled) Palette.accent else Palette.surface,
                                8.dp,
                            ).padding(horizontal = 12.dp, vertical = 4.dp),
                        style = Mono.copy(color = if (enabled) Palette.background else Palette.foreground),
                    )
                },
            ) {
                BasicText(stringResource(R.string.home_integration_toggle), Modifier.padding(end = 8.dp), style = Mono)
            }
            BasicText(stringResource(R.string.home_integration_detail), style = hint)
            BasicText(
                stringResource(if (isHome) R.string.home_integration_default else R.string.home_integration_select),
                Modifier.testTag("home_integration_role"),
                style = Mono.copy(color = if (isHome) Palette.green else Palette.foreground),
            )
            BracketAction(stringResource(R.string.settings_home_app), Palette.accent, Modifier.testTag("home_integration_settings"), chooseHome)
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(Palette.border))
            BasicText(
                stringResource(R.string.home_integration_counts, integration.requests, integration.replies),
                Modifier.testTag("home_integration_counts"),
                style = Mono,
            )
            if (enabled) integration.lastResult?.let { result ->
                BasicText(
                    stringResource(R.string.home_integration_last, stringResource(result.description())),
                    Modifier.testTag("home_integration_last"),
                    style = Mono.copy(color = if (result == QuickstepResult.REPLIED) Palette.green else Palette.foreground),
                )
            }
            BasicText(stringResource(R.string.home_integration_test), style = hint)
        }
    }
}

private fun QuickstepResult.description() = when (this) {
    QuickstepResult.REPLIED -> R.string.home_integration_replied
    QuickstepResult.NO_LAUNCH -> R.string.home_integration_no_launch
    QuickstepResult.EXPIRED -> R.string.home_integration_expired
    QuickstepResult.DIFFERENT_APP -> R.string.home_integration_other_app
    QuickstepResult.DIFFERENT_PROFILE -> R.string.home_integration_other_profile
    QuickstepResult.NO_VISIBLE_ICON -> R.string.home_integration_no_icon
    QuickstepResult.LAYOUT_CHANGED -> R.string.home_integration_layout_changed
    QuickstepResult.AMBIGUOUS -> R.string.home_integration_ambiguous
    QuickstepResult.COVERED -> R.string.home_integration_covered
    QuickstepResult.CALLER -> R.string.home_integration_caller
    QuickstepResult.INVALID -> R.string.home_integration_invalid
    QuickstepResult.UNSUPPORTED -> R.string.home_integration_unsupported
    QuickstepResult.SEND_FAILED -> R.string.home_integration_send_failed
    QuickstepResult.DISABLED -> R.string.home_integration_disabled
    QuickstepResult.NOT_HOME -> R.string.home_integration_not_home
}
