package dev.omalauncher.ui.settings

import android.content.ContentResolver
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.HomeDiagnostics
import dev.omalauncher.R
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ExportStatus(@StringRes val message: Int) {
    Saving(R.string.home_diagnostics_saving),
    Saved(R.string.home_diagnostics_saved),
    Canceled(R.string.home_diagnostics_canceled),
    Failed(R.string.home_diagnostics_failed),
}

@Composable
internal fun HomeDiagnosticsScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<ExportStatus?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        when {
            uri == null -> status = ExportStatus.Canceled
            uri.scheme != ContentResolver.SCHEME_CONTENT -> status = ExportStatus.Failed
            else -> {
                status = ExportStatus.Saving
                scope.launch {
                    val saved = try {
                        withContext(Dispatchers.IO) { HomeDiagnostics.export(context, uri) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    status = if (saved) ExportStatus.Saved else ExportStatus.Failed
                }
            }
        }
    }
    OverlayPanel(stringResource(R.string.home_diagnostics_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(
            Modifier.fillMaxWidth().testTag("home_diagnostics").verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(stringResource(R.string.home_diagnostics_detail), style = Mono)
            BasicText(stringResource(R.string.home_diagnostics_privacy), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            if (status != ExportStatus.Saving) {
                BracketAction(stringResource(R.string.home_diagnostics_export), Palette.accent, Modifier.testTag("home_diagnostics_export")) {
                    if (status != ExportStatus.Saving) {
                        status = ExportStatus.Saving
                        try {
                            create.launch("oml-diagnostics.txt")
                        } catch (_: RuntimeException) {
                            status = ExportStatus.Failed
                        }
                    }
                }
            }
            status?.let { result ->
                val color = when (result) {
                    ExportStatus.Failed -> Palette.red
                    ExportStatus.Saved -> Palette.accent
                    else -> Palette.muted
                }
                BasicText(
                    stringResource(result.message),
                    Modifier.testTag("home_diagnostics_status").semantics { liveRegion = LiveRegionMode.Polite },
                    style = Mono.copy(color = color, fontSize = TextSize.Small),
                )
            }
        }
    }
}
