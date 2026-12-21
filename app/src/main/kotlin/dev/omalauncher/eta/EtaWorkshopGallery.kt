package dev.omalauncher.eta

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime

private val galleryKinds = listOf(EtaWorkshopKind.Widget, EtaWorkshopKind.Program, EtaWorkshopKind.Game)

internal data class EtaWorkshopGalleryRows(val resume: EtaWorkshopState?, val projects: List<EtaWorkshopState>)

internal fun etaWorkshopGalleryRows(states: List<EtaWorkshopState>, kind: EtaWorkshopKind?, query: String): EtaWorkshopGalleryRows {
    val needle = etaHistoryQuery(query)
    if (kind == null && needle.isEmpty()) {
        val recent = states.firstOrNull { it.stage != null } ?: states.firstOrNull()
        return EtaWorkshopGalleryRows(recent, states.filterNot { it.project.id == recent?.project?.id })
    }
    return EtaWorkshopGalleryRows(null, states.filter {
        (kind == null || kind == it.project.kind) &&
            (needle.isEmpty() || etaHistoryQuery(it.project.displayTitle()).contains(needle, ignoreCase = true))
    })
}

@Composable
internal fun EtaWorkshopGallery(
    states: List<EtaWorkshopState>, runtime: Runtime, session: EtaWorkshopSession,
    onOpen: (String) -> Unit, onNew: (EtaWorkshopKind) -> Unit,
) {
    val colors = etaUi
    val focus = LocalFocusManager.current
    val grid = rememberLazyGridState()
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<EtaWorkshopKind?>(null) }
    var installed by rememberSaveable { mutableStateOf(false) }
    val rows = remember(states, kind, query) { etaWorkshopGalleryRows(states, kind, query) }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    fun open(id: String) {
        focus.clearFocus(force = true)
        onOpen(id)
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(138.dp * scale), state = grid, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NewProjects(states.isEmpty()) { option ->
                    focus.clearFocus(force = true)
                    onNew(option)
                }
                EtaActionRow(stringResource(R.string.eta_installed_edit), EtaIcon.File,
                    modifier = Modifier.clip(EtaShapes.control).background(colors.surface)) {
                    focus.clearFocus(force = true)
                    installed = true
                }
            }
        }
        if (states.isEmpty()) return@LazyVerticalGrid
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EtaText(stringResource(R.string.eta_workshop_projects), Modifier.semantics { heading() }, size = 18, strong = true)
                Row(Modifier.fillMaxWidth().clip(EtaShapes.control).background(colors.input),
                    verticalAlignment = Alignment.CenterVertically) {
                    EtaField(query, { query = it.etaTextPrefix(ETA_HISTORY_QUERY_LIMIT) }, stringResource(R.string.eta_workshop_gallery_search),
                        Modifier.weight(1f).onFocusChanged { if (it.isFocused) grid.requestScrollToItem(1) },
                        enclosure = false, icon = EtaIcon.Search)
                    if (query.isNotEmpty()) EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_clear_confirm)) { query = "" }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    for (option in listOf(null) + galleryKinds) {
                        val active = option == kind
                        val shape = CircleShape
                        Box(Modifier.clip(shape).background(if (active) colors.accent else colors.background)
                            .border(.75.dp, if (active) colors.accent else colors.outline, shape)
                            .selectable(active, role = Role.RadioButton) { focus.clearFocus(); kind = option }
                            .heightIn(min = 42.dp).padding(horizontal = 11.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center) {
                            EtaText(stringResource(option?.label() ?: R.string.eta_workshop_gallery_all),
                                color = if (active) colors.onAccent else colors.text, size = 13, strong = active)
                        }
                    }
                }
            }
        }
        rows.resume?.let { state ->
            item(key = state.project.id, span = { GridItemSpan(maxLineSpan) }) {
                GalleryCard(state, resume = true) { open(state.project.id) }
            }
        }
        items(rows.projects, key = { it.project.id }) { state ->
            GalleryCard(state, resume = false) { open(state.project.id) }
        }
        if (rows.resume == null && rows.projects.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EtaText(stringResource(R.string.eta_chat_no_matches), color = colors.secondary)
                EtaPill(stringResource(R.string.eta_workshop_gallery_reset)) {
                    focus.clearFocus()
                    query = ""
                    kind = null
                }
            }
        }
    }
    if (installed) EtaWorkshopInstalledPicker(runtime, session, onClose = { installed = false }) {
        installed = false
        open(it)
    }
}

@Composable
private fun NewProjects(empty: Boolean, onNew: (EtaWorkshopKind) -> Unit) {
    val colors = etaUi
    val fontScale = LocalDensity.current.fontScale
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EtaText(stringResource(R.string.eta_workshop_new), Modifier.semantics { heading() }, size = if (empty) 22 else 18, strong = true)
        if (empty) EtaText(stringResource(R.string.eta_workshop_gallery_intro), color = colors.secondary)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val expanded = empty || maxWidth < 288.dp * fontScale
            fun tile(option: EtaWorkshopKind) = Modifier.clip(EtaShapes.control).background(colors.surface)
                .border(.75.dp, colors.outline, EtaShapes.control).clickable(role = Role.Button) { onNew(option) }
            if (expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (option in galleryKinds) {
                        Row(Modifier.fillMaxWidth().then(tile(option)).padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            GalleryMark(option, Modifier.size(46.dp).background(colors.raised, CircleShape).padding(10.dp))
                            EtaText(stringResource(option.label()), Modifier.weight(1f), size = 17, strong = true)
                            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(14.dp))
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in galleryKinds) {
                        Column(Modifier.weight(1f).then(tile(option)).padding(horizontal = 4.dp, vertical = 13.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            GalleryMark(option, Modifier.size(23.dp))
                            EtaText(stringResource(option.label()), size = 14, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryCard(state: EtaWorkshopState, resume: Boolean, onOpen: () -> Unit) {
    val colors = etaUi
    val project = state.project
    val card = Modifier.fillMaxWidth().clip(EtaShapes.control).background(colors.surface)
        .border(.75.dp, colors.outline, EtaShapes.control).clickable(role = Role.Button, onClick = onOpen).padding(8.dp)
    @Composable fun title() {
        EtaText(project.displayTitle().ifBlank { stringResource(R.string.eta_workshop_new) },
            size = if (resume) 17 else 15, strong = true, maxLines = 2)
        val note = state.stage?.label() ?: R.string.eta_chat_status_wait.takeIf {
            project.messages.lastOrNull()?.kind == EtaWorkshopMessageKind.Question
        }
        val type = stringResource(project.kind.label())
        EtaText(if (note == null) type else "$type · ${stringResource(note)}", color = colors.secondary, size = 13, maxLines = 2)
        EtaWorkshopInstalledBanner(project)
    }
    if (resume) {
        Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GalleryThumbnail(project, Modifier.size(100.dp, 94.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                EtaText(stringResource(R.string.eta_workshop_gallery_continue), size = 12, color = colors.accent, strong = true)
                title()
            }
            EtaMark(EtaIcon.Collapse, colors.secondary, Modifier.padding(end = 6.dp).size(20.dp).rotate(180f))
        }
    } else {
        Column(card) {
            GalleryThumbnail(project, Modifier.fillMaxWidth().height(114.dp))
            Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) { title() }
        }
    }
}

@Composable
private fun GalleryThumbnail(project: EtaWorkshopProject, modifier: Modifier) {
    val colors = etaUi
    val image = rememberEtaWorkshopThumbnail(project)
    Box(modifier.clip(EtaShapes.row).background(colors.background).drawBehind {
        val step = 12.dp.toPx()
        val dot = colors.secondary.copy(alpha = .24f)
        for (x in 0..(size.width / step).toInt()) {
            for (y in 0..(size.height / step).toInt()) {
                drawCircle(dot, .8.dp.toPx(), Offset((x + .5f) * step, (y + .5f) * step))
            }
        }
    }, contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            GalleryMark(project.kind, Modifier.size(50.dp).background(colors.raised, EtaShapes.row).padding(11.dp))
        }
    }
}

@Composable
private fun GalleryMark(kind: EtaWorkshopKind, modifier: Modifier) {
    val ink = etaUi.text
    Canvas(modifier) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            val line = Stroke(1.6f, cap = StrokeCap.Round)
            when (kind) {
                EtaWorkshopKind.Widget -> {
                    for (x in listOf(3f, 14f)) for (y in listOf(3f, 14f)) {
                        drawRoundRect(ink, Offset(x, y), Size(7f, 7f), CornerRadius(1.6f), style = line)
                    }
                }
                EtaWorkshopKind.Program -> {
                    drawRoundRect(ink, Offset(2.5f, 3.5f), Size(19f, 17f), CornerRadius(3f), style = line)
                    drawLine(ink, Offset(3f, 9f), Offset(21f, 9f), line.width)
                    drawCircle(ink, .86f, Offset(6f, 6.25f))
                    drawCircle(ink, .86f, Offset(9f, 6.25f))
                }
                EtaWorkshopKind.Game -> {
                    drawPath(Path().apply {
                        moveTo(8f, 5f)
                        lineTo(16f, 5f)
                        cubicTo(20f, 5f, 21f, 10f, 22f, 17f)
                        cubicTo(22.5f, 21f, 19.5f, 21f, 15f, 15.5f)
                        lineTo(9f, 15.5f)
                        cubicTo(4.5f, 21f, 1.5f, 21f, 2f, 17f)
                        cubicTo(3f, 10f, 4f, 5f, 8f, 5f)
                        close()
                    }, ink, style = line)
                    drawLine(ink, Offset(6f, 10.5f), Offset(10f, 10.5f), line.width, StrokeCap.Round)
                    drawLine(ink, Offset(8f, 8.5f), Offset(8f, 12.5f), line.width, StrokeCap.Round)
                    drawCircle(ink, 1f, Offset(15f, 11.5f))
                    drawCircle(ink, 1f, Offset(17.5f, 9f))
                }
            }
        }
    }
}
