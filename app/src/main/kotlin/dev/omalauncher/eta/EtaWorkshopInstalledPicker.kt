package dev.omalauncher.eta

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun EtaWorkshopInstalledBanner(project: EtaWorkshopProject) {
    val origin = project.installed ?: return
    EtaText(stringResource(R.string.eta_installed_draft, origin.fileName), color = etaUi.secondary, size = 12, maxLines = 2)
}

@Composable
internal fun EtaWorkshopInstalledPicker(
    runtime: Runtime, session: EtaWorkshopSession, onClose: () -> Unit, onOpen: (String) -> Unit,
) {
    val engine = runtime.widgets
    val colors = etaUi
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    var opening by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val choices = engine.specs.mapNotNull { EtaWorkshopInstalled.from(it, engine::isOwnWidget) }
    EtaMobileSheet(stringResource(R.string.eta_installed_edit), onClose = { if (!opening) onClose() }) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 530.dp), state = scroll,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                !engine.allLoaded -> item { EtaText(stringResource(R.string.eta_ws_checking), color = colors.secondary) }
                choices.isEmpty() -> item { EtaText(stringResource(R.string.eta_installed_empty), color = colors.secondary) }
                else -> {
                    item { EtaText(stringResource(R.string.eta_installed_notice), size = 14, color = colors.secondary) }
                    problem?.let { message -> item { EtaText(stringResource(message), size = 14, color = colors.danger) } }
                    items(choices, key = { it.fileName }) { widget ->
                        val existing = session.projects.values.firstOrNull {
                            it.project.fileName == widget.fileName && it.project.publishedSha == widget.sha
                        }
                        val page = stringResource(R.string.eta_ws_page, widget.page)
                        val label = if (existing == null) widget.title else
                            stringResource(R.string.eta_workshop_gallery_continue) + " · " + widget.title
                        EtaActionRow(label, EtaIcon.Frame, detail = "$page · ${widget.fileName}", enabled = !opening) {
                            if (opening) return@EtaActionRow
                            if (runtime.context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) {
                                problem = R.string.eta_ws_denied
                                scroll.requestScrollToItem(0)
                            } else if (existing != null) {
                                onOpen(existing.project.id)
                            } else {
                                opening = true
                                problem = null
                                scope.launch {
                                    try {
                                        val project = session.importInstalled(widget)
                                        onOpen(project.id)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: IllegalArgumentException) {
                                        problem = R.string.eta_installed_unsupported
                                    } catch (_: Exception) {
                                        problem = R.string.eta_ws_stale
                                    } finally {
                                        opening = false
                                        if (problem != null) scroll.requestScrollToItem(0)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
