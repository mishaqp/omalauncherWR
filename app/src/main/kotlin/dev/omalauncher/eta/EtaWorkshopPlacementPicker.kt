package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.OwlKind

@Composable
internal fun EtaWorkshopPlacementPicker(
    runtime: Runtime, project: EtaWorkshopProject, candidate: EtaWorkshopChecked, enabled: Boolean,
): EtaWorkshopPlacement? {
    val engine = runtime.widgets
    if (!engine.allLoaded) {
        EtaText(stringResource(R.string.eta_ws_checking), size = 13, color = etaUi.secondary)
        return null
    }
    val name = project.fileName
    val before = remember(runtime, name, candidate.sha) { DeskState.capture(runtime) }
    val original = before.widgets[name]
    if (before.grid == null) {
        EtaText(stringResource(R.string.eta_studio_grid), size = 13, color = etaUi.secondary)
        return null
    }
    if ((original != null) != (project.publishedSha != null) ||
        original != null && original.kind != OwlKind.Widget) {
        EtaText(stringResource(R.string.eta_ws_stale), size = 13, color = etaUi.danger)
        return null
    }
    val slots = remember(before, candidate.sha) { before.etaWorkshopCells(name, candidate.program.size, candidate.program.minSize) }
    val pages = slots.keys.toList()
    val first = pages.firstOrNull { slots[it] != null }
    if (first == null) {
        EtaText(stringResource(if (pages.isEmpty()) R.string.eta_personal_no_page else R.string.eta_workshop_no_room),
            size = 13, color = etaUi.secondary)
        return null
    }
    var selected by remember(before, candidate.sha) {
        mutableIntStateOf(original?.page ?: engine.activePage.takeIf { slots[it] != null } ?: first)
    }
    val scroll = rememberLazyListState(pages.indexOf(selected).coerceAtLeast(0))
    LazyRow(Modifier.selectableGroup(), state = scroll, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(pages, key = { it }) { page ->
            val cell = slots[page]
            val label = stringResource(R.string.eta_ws_page, page)
            EtaPill(if (cell == null) label else "$label · ${cell.w}×${cell.h}",
                enabled = enabled && cell != null, selected = page == selected) { selected = page }
        }
    }
    return slots[selected]?.let { EtaWorkshopPlacement(runtime, before, name, candidate.sha, selected, it) }
}
