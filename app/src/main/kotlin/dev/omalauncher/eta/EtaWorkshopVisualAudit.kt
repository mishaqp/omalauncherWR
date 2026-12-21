package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.delay

internal class EtaWorkshopVisualAudit {
    private var expanded by mutableStateOf(false)
    private var scanning by mutableStateOf(false)
    private var current by mutableStateOf<EtaWorkshopVisualReport?>(null)
    private var scanned by mutableStateOf(emptyList<EtaWorkshopVisualReport>())
    private var unavailable by mutableStateOf(false)

    fun scanningAt(sizes: List<Pair<Int, Int>>) = if (scanning) sizes.getOrNull(scanned.size) else null

    @Composable
    fun Control(
        measure: EtaWorkshopVisualMeasure, size: Pair<Int, Int>?, sizes: List<Pair<Int, Int>>,
        compact: Boolean, onVisual: (EtaWorkshopVisualReport?) -> Unit,
    ) {
        val density = LocalDensity.current.density
        val notify by rememberUpdatedState(onVisual)
        LaunchedEffect(this, measure, size, density, scanning) {
            if (!scanning) {
                current = null
                notify(null)
            }
            repeat(3) { withFrameNanos {} }
            if (scanning) {
                val report = measure.report(size, density)
                if (report != null) scanned = scanned + report else unavailable = true
                if (report == null || scanned.size == sizes.size) scanning = false
            } else {
                do {
                    val report = measure.report(size, density)
                    if (current != report) {
                        current = report
                        notify(report)
                    }
                    delay(100)
                    measure.changes.receive()
                    withFrameNanos {}
                } while (true)
            }
        }
        val title = stringResource(R.string.eta_visual_title)
        val count = current?.warnings?.size ?: 0
        val icon = if (count > 0) EtaIcon.Alert else EtaIcon.Frame
        val description = if (count > 0) "$title · $count" else title
        if (compact) {
            Box {
                EtaIconButton(icon, description) { expanded = true }
                if (count > 0) EtaText(count.toString(), Modifier.align(Alignment.TopEnd), size = 11, color = etaUi.danger, strong = true)
            }
        } else {
            EtaPill(description, icon = icon, onClick = { expanded = true })
        }
        if (expanded) {
            EtaMobileSheet(title, onClose = {
                expanded = false
                scanning = false
                unavailable = false
                scanned = emptyList()
            }) {
                Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaText(stringResource(R.string.eta_visual_scope), size = 13, color = etaUi.secondary)
                    if (sizes.isNotEmpty()) {
                        EtaPill(stringResource(if (scanning) R.string.settings_checking else R.string.eta_visual_scan),
                            enabled = !scanning, icon = EtaIcon.Frame, modifier = Modifier.fillMaxWidth()) {
                            unavailable = false
                            scanned = emptyList()
                            scanning = true
                        }
                    }
                    if (unavailable) {
                        EtaText(stringResource(R.string.eta_chat_capture_unavailable), size = 13, color = etaUi.danger)
                    }
                    if (scanning || scanned.isNotEmpty()) {
                        for (report in scanned) EtaWorkshopVisualDetails(report)
                    } else {
                        current?.let { EtaWorkshopVisualDetails(it) }
                            ?: EtaText(stringResource(R.string.settings_checking), size = 13, color = etaUi.secondary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EtaWorkshopVisualDetails(report: EtaWorkshopVisualReport) {
    val grid = report.cells?.let { "${it.first} × ${it.second} · " }.orEmpty()
    EtaText("$grid${report.widthDp} × ${report.heightDp} dp", size = 15, strong = true)
    EtaText(stringResource(R.string.eta_visual_counts, report.measured, report.warnings.size), size = 13, color = etaUi.secondary)
    for (warning in report.warnings) {
        val text = when (warning.issue) {
            EtaWorkshopTextIssue.Clipped -> stringResource(R.string.eta_visual_clipped, warning.site.toString())
            EtaWorkshopTextIssue.Ellipsis -> stringResource(R.string.eta_visual_ellipsis, warning.site.toString())
            EtaWorkshopTextIssue.Overlap -> stringResource(R.string.eta_visual_overlap, warning.site.toString(), warning.other.toString())
        }
        EtaText(text, size = 14)
    }
}
