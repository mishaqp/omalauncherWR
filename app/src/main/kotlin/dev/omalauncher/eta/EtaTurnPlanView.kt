package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaTurnPlan.heading() = stringResource(R.string.eta_plan_count, completedCount, steps.size)

@Composable
internal fun EtaTurnPlanSteps(plan: EtaTurnPlan, collapsible: Boolean = false) {
    if (plan.steps.isEmpty()) return
    var expanded by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<EtaPlanSelection?>(null) }
    val colors = etaUi
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (collapsible) EtaTurnProgressLine(plan.heading(), expanded) { expanded = !expanded }
        EtaTaskBar(plan.completedCount.toFloat() / plan.steps.size)
        if (expanded) for ((index, step) in plan.steps.withIndex()) {
            val current = step.status == EtaPlanStatus.Active && plan.outcome == null
            val completed = step.status == EtaPlanStatus.Done
            val label = stringResource(plan.stepLabel(step.status))
            val position = stringResource(R.string.eta_plan_position, index + 1, plan.steps.size)
            val highlight = if (current) Modifier.background(colors.accentSoft) else Modifier
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(EtaShapes.row).then(highlight)
                .testTag("eta_plan_view_$index")
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.eta_result_details)) {
                    selected = plan.selection(index)
                }.padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).background(if (current) colors.accent else colors.raised, CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (completed) EtaMark(EtaIcon.Check, colors.text, Modifier.size(14.dp))
                    else Box(Modifier.size(7.dp).background(if (current) colors.onAccent else colors.secondary, CircleShape))
                }
                Column(Modifier.weight(1f)) {
                    EtaText("$position · $label", size = 12, strong = current, color = if (current) colors.text else colors.secondary)
                    EtaText(step.text, size = 14, strong = current, maxLines = 2)
                }
                EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(14.dp).rotate(direction))
            }
        }
    }
    val focus = selected ?: return
    val index = focus.resolve(plan)
    if (index == null) {
        LaunchedEffect(focus) { selected = null }
        return
    }
    EtaPlanStepDetails(plan, index, select = { selected = plan.selection(it) }, close = { selected = null })
}

@Composable
private fun EtaPlanStepDetails(plan: EtaTurnPlan, index: Int, select: (Int) -> Unit, close: () -> Unit) {
    val step = plan.steps[index]
    val current = plan.currentIndex
    val title = stringResource(R.string.eta_plan_position, index + 1, plan.steps.size)
    EtaMobileSheet(title, close, secure = true) {
        key(index, step.text) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp).testTag("eta_plan_step_details"),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                EtaText(stringResource(plan.stepLabel(step.status)), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = etaUi.secondary, size = 14, strong = true)
                SelectionContainer { EtaText(step.text, size = 17) }
                if (plan.steps.size > 1) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EtaIconButton(EtaIcon.Collapse, stringResource(R.string.eta_plan_previous), enabled = index > 0) {
                            select(index - 1)
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (current != null && current != index) {
                                EtaPill(stringResource(R.string.eta_plan_current), modifier = Modifier.testTag("eta_plan_current")) {
                                    select(current)
                                }
                            } else EtaText(plan.heading(), size = 13, color = etaUi.secondary)
                        }
                        Box(Modifier.rotate(180f)) {
                            EtaIconButton(EtaIcon.Collapse, stringResource(R.string.eta_plan_next), enabled = index < plan.steps.lastIndex) {
                                select(index + 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
