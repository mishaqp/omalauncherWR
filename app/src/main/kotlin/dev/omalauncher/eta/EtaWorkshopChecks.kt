package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.widgets.lang.Compiler
import kotlinx.coroutines.CancellationException

@Composable
internal fun EtaWorkshopChecked.compilerStatus() =
    stringResource(R.string.eta_workshop_checked, program.level, Compiler.LEVEL)

internal suspend fun etaTestWorkshopReply(
    check: (String) -> EtaWorkshopChecked,
    render: suspend (EtaWorkshopChecked, EtaWorkshopProbeScenario) -> Boolean = { _, _ -> false },
    reply: suspend (previous: String?, diagnostic: String?) -> String,
): EtaWorkshopReply {
    val result = etaWorkshopReply(check = { code ->
        val checked = check(code)
        checked.copy(checks = etaWorkshopProbe(checked).also { it.requirePassed() })
    }, reply = reply)
    if (result !is EtaWorkshopReply.Build) return result
    val checks = requireNotNull(result.checked.checks)
    val scenarios = checks.scenarios.map { scenario ->
        if (scenario.inconclusive) return@map scenario
        val rendered = try {
            render(result.checked, scenario)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        scenario.copy(rendered = rendered)
    }
    return result.copy(checked = result.checked.copy(checks = EtaWorkshopProbeReport(scenarios)))
}

internal fun etaWorkshopSelection(strokes: List<EtaImageStroke>, report: EtaWorkshopVisualReport?): Int? {
    if (report == null) return null
    val area = etaWorkshopMarkedRegion(strokes) ?: return null
    val point = strokes.singleOrNull()?.points?.singleOrNull()
    val x = point?.x ?: ((area.left + area.right) / 2)
    val y = point?.y ?: ((area.top + area.bottom) / 2)
    return report.nearestLine(x, y)
}

internal fun etaWorkshopSuggestedDraft(draft: String, suggestion: String): String? {
    val result = if (draft.isBlank()) suggestion else "$draft\n$suggestion"
    return result.takeIf { it.length <= 4096 && it.isNotBlank() }
}

@Composable
internal fun EtaWorkshopChecks(
    report: EtaWorkshopProbeReport?, interactiveError: String?, visual: EtaWorkshopVisualReport?, enabled: Boolean,
    onRepair: ((String) -> Unit)?, generated: Boolean = false,
) {
    val colors = etaUi
    var details by remember { mutableStateOf(false) }
    val visualDiagnostic = remember(visual) { visual?.diagnostic() }
    val diagnostic = listOfNotNull(interactiveError, report?.diagnostic, visualDiagnostic).distinct().joinToString("\n").etaTextPrefix(2000)
    val passed = report?.scenarios?.count { !it.inconclusive && it.diagnostic == null } ?: 0
    val title = stringResource(R.string.eta_studio_checks)
    val complete = report?.passed == true && (!generated || report.verified)
    val tint = when {
        interactiveError != null || report?.diagnostic != null -> colors.danger
        complete && visualDiagnostic == null -> colors.success
        else -> colors.secondary
    }
    Row(Modifier.fillMaxWidth().clip(EtaShapes.row).clickable(enabled = report != null) { details = true }
        .heightIn(min = 40.dp).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        EtaMark(when {
            diagnostic.isNotBlank() -> EtaIcon.Alert
            complete -> EtaIcon.Check
            else -> EtaIcon.Info
        }, tint, Modifier.size(16.dp))
        EtaText(title, Modifier.weight(1f), size = 13, maxLines = 1)
        EtaText(if (report == null) stringResource(R.string.settings_checking) else "$passed / ${report.scenarios.size}",
            color = tint, size = 13, maxLines = 1)
        EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(12.dp))
    }
    if (generated && report != null) {
        EtaText(stringResource(R.string.eta_studio_previews, report.rendered, report.scenarios.size), size = 13, color = tint)
        if (!report.verified) EtaText(stringResource(R.string.eta_studio_not_checked), size = 13, color = colors.secondary)
    }
    if (details && report != null) EtaMobileSheet(title, onClose = { details = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EtaText(stringResource(R.string.eta_studio_checks_note), color = colors.secondary, size = 13)
            for (scenario in report.scenarios) {
                val ink = when {
                    scenario.inconclusive || generated && !scenario.rendered -> colors.secondary
                    scenario.diagnostic == null -> colors.success
                    else -> colors.danger
                }
                Column(Modifier.fillMaxWidth().clip(EtaShapes.control).background(colors.raised).padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EtaMark(when {
                            scenario.inconclusive || generated && !scenario.rendered -> EtaIcon.Info
                            scenario.diagnostic == null -> EtaIcon.Check
                            else -> EtaIcon.Alert
                        }, ink, Modifier.size(16.dp))
                        val grid = scenario.cells?.let { " · ${it.first}×${it.second}" }.orEmpty()
                        EtaText("${scenario.width}×${scenario.height} dp$grid", Modifier.weight(1f), size = 14)
                        EtaText(stringResource(R.string.eta_studio_steps, scenario.steps), color = colors.secondary, size = 12)
                    }
                    if (generated && !scenario.rendered) {
                        EtaText(stringResource(R.string.eta_review_preview_blocked), color = colors.secondary, size = 13)
                    }
                    scenario.diagnostic?.let { EtaText(it, color = ink, size = 13) }
                }
            }
            interactiveError?.let { EtaText(it, color = colors.danger, size = 13) }
            visual?.takeIf { it.warnings.isNotEmpty() }?.let { EtaWorkshopVisualDetails(it) }
            if (diagnostic.isNotBlank() && onRepair != null) {
                val fix = stringResource(R.string.eta_studio_fix)
                EtaPill(fix, enabled = enabled, primary = true, icon = EtaIcon.Chat, modifier = Modifier.fillMaxWidth()) {
                    details = false
                    onRepair("$fix\n$diagnostic")
                }
            }
        }
    }
}
