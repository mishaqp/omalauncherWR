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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaTurnPlanCard(plan: EtaTurnPlan, onExpand: () -> Unit, modifier: Modifier = Modifier) {
    val colors = etaUi
    val canExpand = plan.steps.size > 3
    var expanded by rememberSaveable { mutableStateOf(false) }
    val showAll = canExpand && expanded
    val toggle = {
        expanded = !expanded
        if (expanded) onExpand()
    }
    val action = if (!canExpand) Modifier else Modifier.clickable(role = Role.Button, onClick = toggle).semantics {
        if (showAll) collapse { toggle(); true } else expand { toggle(); true }
    }
    val ending = when (plan.outcome) {
        EtaRunOutcome.Failed -> R.string.eta_run_failed
        EtaRunOutcome.Stopped -> R.string.eta_run_stopped
        EtaRunOutcome.Paused -> R.string.eta_run_paused
        else -> null
    }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().then(action).heightIn(min = if (canExpand) 44.dp else 30.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EtaText(stringResource(R.string.eta_chat_plan), Modifier.weight(1f).semantics { heading() }, size = 14, strong = true)
            if (canExpand) EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(14.dp).rotate(if (showAll) 180f else 0f))
        }
        if (ending != null) EtaText(stringResource(ending), Modifier.padding(horizontal = 10.dp), size = 12,
            color = if (plan.outcome == EtaRunOutcome.Failed) colors.danger else colors.secondary)
        for (step in if (showAll) plan.steps else plan.preview()) {
            val label = when (step.status) {
                EtaPlanStatus.Done -> R.string.eta_chat_plan_done
                EtaPlanStatus.Active -> if (plan.outcome == null) R.string.eta_chat_plan_now else R.string.eta_chat_plan_last
                EtaPlanStatus.Pending -> R.string.eta_chat_plan_next
            }
            val (icon, color) = when (step.status) {
                EtaPlanStatus.Done -> EtaIcon.Check to colors.success
                EtaPlanStatus.Active -> when (plan.outcome) {
                    EtaRunOutcome.Failed -> EtaIcon.Alert to colors.danger
                    EtaRunOutcome.Stopped -> EtaIcon.Stop to colors.accent
                    else -> EtaIcon.Clock to colors.accent
                }
                EtaPlanStatus.Pending -> EtaIcon.Chevron to colors.secondary
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EtaMark(icon, color, Modifier.size(13.dp))
                EtaText(step.text, Modifier.weight(1f), size = 13, strong = step.status == EtaPlanStatus.Active,
                    maxLines = if (showAll) Int.MAX_VALUE else 2)
                EtaText(stringResource(label), Modifier.weight(.42f, fill = false), size = 11, color = color)
            }
        }
    }
}
