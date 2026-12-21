package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class CompareFrame(
    val name: String, val size: EtaWorkshopFrameSize, val checked: EtaWorkshopChecked, val inputs: Map<String, Value>,
)

@Composable
private fun rememberFrame(
    project: EtaWorkshopProject, source: String, check: (EtaWorkshopProject, String) -> EtaWorkshopChecked,
    samples: Map<String, Value>,
): Result<CompareFrame>? {
    val window = LocalWindowInfo.current.containerSize
    val columns = LauncherStyle.style[Style.COLUMNS]
    if (window.width < 1 || window.height < 1) return null
    return key(project.id, project.kind, project.assets, source, columns, window) {
        produceState<Result<CompareFrame>?>(null) {
            value = try {
                val checked = withContext(Dispatchers.IO) { check(project, source) }
                val size = etaWorkshopFrameSize(checked.program, columns, window.width, window.height)
                Result.success(CompareFrame(project.fileName, size, checked, samples))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(e)
            }
        }.value
    }
}

@Composable
internal fun EtaWorkshopCompare(
    project: EtaWorkshopProject, version: EtaWorkshopRevision, label: String,
    check: (EtaWorkshopProject, String) -> EtaWorkshopChecked, modifier: Modifier,
) {
    val current = stringResource(R.string.eta_project_history_current)
    val samples = remember(project.id) { EtaWorkshopLabData().samples(EtaWorkshopSource.entries) }
    val before = rememberFrame(project, project.source, check, samples)
    val after = if (project.source == version.source) before else rememberFrame(project, version.source, check, samples)
    var expanded by remember(project.id, project.source, version) { mutableStateOf<Boolean?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EtaText(stringResource(R.string.eta_compare_hint), size = 12, color = etaUi.secondary)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val stack = maxWidth < 300.dp * scale || project.kind == EtaWorkshopKind.Widget && maxHeight > maxWidth
            val area = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .height(maxOf(maxHeight, (if (stack) 310.dp else 180.dp) * scale))
            val gap = Arrangement.spacedBy(8.dp)
            if (stack) {
                Column(area, verticalArrangement = gap) {
                    CompareCard(current, project.title, before, Modifier.weight(1f)) { expanded = false }
                    CompareCard(label, version.title, after, Modifier.weight(1f)) { expanded = true }
                }
            } else {
                Row(area, horizontalArrangement = gap) {
                    CompareCard(current, project.title, before, Modifier.weight(1f)) { expanded = false }
                    CompareCard(label, version.title, after, Modifier.weight(1f)) { expanded = true }
                }
            }
        }
    }
    expanded?.let { selected ->
        EtaMobileSheet(stringResource(R.string.eta_compare_visual), onClose = { expanded = null }, secure = true) {
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EtaPill(current, selected = !selected, modifier = Modifier.weight(1f)) { expanded = false }
                EtaPill(label, selected = selected, modifier = Modifier.weight(1f)) { expanded = true }
            }
            CompareImage(if (selected) after else before, Modifier.fillMaxWidth().weight(1f).padding(12.dp))
        }
    }
}

@Composable
private fun CompareCard(label: String, title: String, frame: Result<CompareFrame>?, modifier: Modifier, expand: () -> Unit) {
    val colors = etaUi
    val shape = EtaShapes.control
    Column(modifier.clip(shape).background(colors.surface).border(.75.dp, colors.outline, shape)
        .clickable(enabled = frame?.isSuccess == true, role = Role.Button, onClick = expand)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f)) {
                EtaText(label, size = 14, strong = true, maxLines = 2)
                val size = frame?.getOrNull()?.size?.cells?.let { "${it.first} × ${it.second}" }
                val detail = listOfNotNull(size, title.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (detail.isNotEmpty()) EtaText(detail, size = 12, color = colors.secondary, maxLines = 1)
            }
            if (frame?.isSuccess == true) EtaMark(EtaIcon.Fullscreen, colors.secondary, Modifier.size(16.dp))
        }
        CompareImage(frame, Modifier.fillMaxWidth().weight(1f).padding(horizontal = 6.dp).padding(bottom = 6.dp))
    }
}

@Composable
private fun CompareImage(frame: Result<CompareFrame>?, modifier: Modifier) {
    Box(modifier.clip(EtaShapes.row), contentAlignment = Alignment.Center) {
        val draft = frame?.getOrNull()
        if (draft != null) {
            val size = draft.size
            val area = Modifier.fillMaxSize().background(Palette.background)
                .focusProperties { canFocus = false }.clearAndSetSemantics {}
                .layout { measurable, constraints ->
                    val child = measurable.measure(Constraints.fixed(size.width, size.height))
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val fit = minOf(width.toFloat() / size.width, height.toFloat() / size.height)
                    layout(width, height) {
                        child.placeWithLayer(((width - size.width * fit) / 2).toInt(), ((height - size.height * fit) / 2).toInt()) {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = fit
                            scaleY = fit
                        }
                    }
                }
            EtaWorkshopDraftPreview(draft.name, draft.checked, area, size, draft.inputs)
            Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
        } else {
            EtaText(stringResource(if (frame == null) R.string.eta_screen_rendering else R.string.eta_review_preview_blocked),
                Modifier.padding(8.dp), color = etaUi.secondary, size = 13)
        }
    }
}
