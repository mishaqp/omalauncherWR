package dev.omalauncher.eta

import android.content.ClipData
import android.content.ClipboardManager
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaRecoverySheet(
    rows: List<EtaRecoveryCheck>,
    loading: Boolean,
    onClose: () -> Unit,
    onContinue: () -> Unit,
    onRecheck: () -> Unit,
    @StringRes problem: Int? = null,
    canContinue: Boolean = true,
    waitingForNetwork: Boolean = false,
) {
    val colors = etaUi
    val files = remember(rows) { etaRecoveryLatestFiles(rows) }
    EtaMobileSheet(stringResource(R.string.eta_recovery_review), onClose = onClose) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { EtaText(stringResource(R.string.eta_recovery_overview), size = 14, color = colors.secondary) }
            if (loading) item { EtaText(stringResource(R.string.settings_checking), size = 14, color = colors.secondary) }
            if (problem != null) item { EtaText(stringResource(problem), size = 14, color = colors.danger) }
            if (!loading && problem == null && rows.isEmpty()) item {
                EtaText(stringResource(R.string.eta_recovery_no_steps), size = 14, color = colors.secondary)
            }
            if (files.isNotEmpty() || problem != null) item {
                EtaPill(stringResource(R.string.eta_recovery_recheck), enabled = !loading, onClick = onRecheck)
            }
            if (files.isNotEmpty()) item { EtaText(stringResource(R.string.eta_recovery_files), strong = true, size = 14) }
            items(files, key = { "file:${it.file.path}" }) { file -> EtaRecoveryFileRow(file) }
            items(rows, key = { "step:${it.step.id}" }) { row -> EtaRecoveryStepRow(row) }
        }
        if (waitingForNetwork) {
            EtaText(stringResource(R.string.eta_codex_wait_to_continue), Modifier.padding(horizontal = 16.dp), size = 13,
                color = colors.secondary)
        }
        EtaPill(stringResource(R.string.eta_recovery_continue), enabled = !loading && canContinue,
            primary = true, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            onClick = onContinue)
    }
}

@Composable
private fun EtaRecoveryStepRow(row: EtaRecoveryCheck) {
    val colors = etaUi
    val name = when (row.step.name) {
        "commandExecution" -> stringResource(R.string.eta_chat_tool_command)
        "fileChange" -> stringResource(R.string.eta_chat_tool_files)
        "webSearch" -> stringResource(R.string.eta_chat_tool_search)
        else -> row.step.name
    }
    val status = if (row.step.status == EtaToolStatus.PackageMayContinue) stringResource(row.step.status.label())
        else stringResource(row.step.status.label(), name)
    Column(Modifier.fillMaxWidth().background(colors.raised, RoundedCornerShape(10.dp)).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EtaText(stringResource(R.string.eta_recovery_reported, status), size = 13, strong = true)
        if (row.files.isEmpty()) EtaText(stringResource(R.string.eta_recovery_unverified), size = 12, color = colors.secondary)
    }
}

@Composable
internal fun EtaRecoveryFileRow(check: EtaRecoveryFileCheck) {
    val colors = etaUi
    val context = LocalContext.current
    val state = when (check.state) {
        EtaRecoveryFileState.Matches -> R.string.eta_recovery_matches
        EtaRecoveryFileState.Different -> R.string.eta_recovery_different
        EtaRecoveryFileState.Missing -> R.string.eta_recovery_missing
        EtaRecoveryFileState.Present -> R.string.eta_recovery_present
        EtaRecoveryFileState.Unverified -> R.string.eta_recovery_unverified
    }
    val copy = stringResource(R.string.eta_recovery_copy_path)
    Row(Modifier.fillMaxWidth().background(colors.raised, RoundedCornerShape(10.dp)).padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            EtaText(check.file.path, size = 13, maxLines = 4)
            EtaText(stringResource(state), size = 12,
                color = if (check.state == EtaRecoveryFileState.Matches) colors.success else colors.secondary)
        }
        EtaPill(copy) {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(copy, check.file.path))
        }
    }
}
