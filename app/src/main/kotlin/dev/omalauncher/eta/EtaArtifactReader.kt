package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun etaChatFiles(model: EtaChatModel): Map<String, List<EtaChatFile>> {
    val library = model.artifactLibrary
    val change by library.changes.collectAsState()
    val chat = model.sessionId
    val scope = model.historyTarget
    val files by key(library, chat, scope) {
        produceState<Map<String, List<EtaChatFile>>>(emptyMap(), change) {
            value = withContext(Dispatchers.IO) {
                try {
                    library.chatFiles(chat, scope)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
            }
        }
    }
    return files
}

@Composable
internal fun EtaChatArtifact(library: EtaArtifactLibrary, item: EtaArtifact, onClose: () -> Unit) {
    if (item.format.text) {
        EtaTextFileReader(item.label.ifBlank { item.name }, item.id, onClose) {
            library.bytes(item)?.let(::etaArtifactText)
        }
    } else EtaArtifactDetails(library, item, onClose, onClose, onAttach = null, onAttached = onClose)
}

@Composable
internal fun EtaTextFileReader(name: String, identity: Any, onClose: () -> Unit, load: () -> String?) {
    val blocks by key(identity) {
        produceState<List<String>?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    load()?.let(::etaFileBlocks).orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
    }
    EtaMobileSheet(name, onClose = onClose, secure = true) {
        val content = blocks
        val label = when {
            content == null -> R.string.settings_checking
            content.isEmpty() -> R.string.eta_chat_attach_unreadable
            else -> R.string.eta_file_read_only
        }
        EtaText(stringResource(label), Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            color = etaUi.secondary, size = 13)
        if (!content.isNullOrEmpty()) LeftToRight {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.Top) {
                items(content) { block ->
                    SelectionContainer {
                        BasicText(block.removeSuffix("\n").removeSuffix("\r"), Modifier.fillMaxWidth(),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp,
                                lineHeight = 20.sp, color = etaUi.text))
                    }
                }
            }
        }
    }
}
