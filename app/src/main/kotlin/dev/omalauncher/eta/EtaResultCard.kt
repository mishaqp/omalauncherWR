package dev.omalauncher.eta

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import dev.omalauncher.R
import kotlinx.coroutines.delay

@Composable
internal fun EtaResultCard(tool: EtaToolCard, onChanges: (() -> Unit)?) {
    val colors = etaUi
    val credentials = EtaChatSessions.savedProfiles?.distinctCredentials.orEmpty()
    val view = remember(tool, credentials) { tool.resultView(credentials) }
    var details by remember(tool) { mutableStateOf(false) }
    val failed = tool.status == EtaToolStatus.Failed
    val ink = if (failed) colors.danger else colors.text
    val name = remember(tool.name, tool.toolId) {
        val name = tool.name.etaTextPrefix(96).filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        val checkId = EtaArchCheck.storedId(tool.name, tool.toolId)
        checkId?.let { "$name · #${it.takeLast(8)}" } ?: name
    }
    SelectionContainer(Modifier.fillMaxWidth().testTag("eta_step_output").padding(bottom = 8.dp)) {
        Column(Modifier.fillMaxWidth().clip(EtaShapes.control).background(colors.raised)
            .padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EtaMark(when (tool.name) {
                    "fileChange", "arch_write_file", "owl_write", "arch_read_file" -> EtaIcon.File
                    "commandExecution", "arch_run", ANDROID_ROOT_RUN -> EtaIcon.Terminal
                    "webSearch", "arch_search_files" -> EtaIcon.Search
                    else -> EtaIcon.Info
                }, colors.secondary, Modifier.size(15.dp))
                ResultText(name, colors.secondary, Modifier.weight(1f))
                tool.durationMs?.let { EtaText(etaElapsedLabel(it), size = 12, color = colors.secondary) }
                if (view != null) DisableSelection { CopyResult(view.details) }
            }
            tool.archCheck?.let { check ->
                val latest by check.progress.collectAsState()
                latest?.let { status ->
                    val bytes = Formatter.formatShortFileSize(LocalContext.current, status.bytes)
                    EtaText(stringResource(R.string.eta_arch_check_output, etaElapsedLabel(status.elapsedMs), bytes),
                        size = 12, color = colors.secondary)
                }
            }
            tool.commandLabel?.let { ResultText(it, colors.text) }
            if (view != null) {
                val expandable = view.hasSummary || view.details.length > 240 || view.details.count { it == '\n' } >= 7
                when {
                    details || !view.hasSummary -> ResultText(view.details, ink,
                        lines = if (expandable && !details) 7 else Int.MAX_VALUE)
                    else -> ResultSummary(view, ink)
                }
                if (view.shortened) EtaText(stringResource(R.string.eta_artifacts_preview_short), size = 12, color = colors.secondary)
                if (expandable) DisableSelection {
                    EtaPill(stringResource(if (details) R.string.eta_result_less else R.string.eta_result_details),
                        icon = if (details) EtaIcon.Collapse else EtaIcon.Expand,
                        modifier = Modifier.fillMaxWidth().testTag("eta_result_details")) { details = !details }
                }
            } else if (tool.status != EtaToolStatus.Running && tool.commandLabel == null) {
                EtaText(stringResource(R.string.eta_result_no_output), size = 13, color = colors.secondary)
            }
            if (onChanges != null) DisableSelection {
                EtaPill(stringResource(R.string.eta_result_task_changes), icon = EtaIcon.Workspace,
                    modifier = Modifier.fillMaxWidth().testTag("eta_result_changes"), onClick = onChanges)
            }
        }
    }
}

@Composable
private fun ResultSummary(view: EtaToolResultView, ink: Color) {
    view.exitCode?.let { code ->
        EtaText(stringResource(R.string.eta_result_exit, code), size = 13,
            color = if (code == 0) etaUi.secondary else etaUi.danger, strong = true)
    }
    if (view.timedOut) EtaText(stringResource(R.string.eta_result_timeout), size = 13, color = etaUi.danger)
    view.verified?.let { ok ->
        EtaText(stringResource(if (ok) R.string.eta_review_written else R.string.eta_recovery_unverified),
            size = 13, color = if (ok) etaUi.success else etaUi.danger)
    }
    view.compiled?.let { file ->
        EtaText(stringResource(R.string.eta_review_compiled), size = 13, color = etaUi.success)
        ResultText(file, ink)
    }
    view.output?.let { ResultText(it, ink, lines = 7) }
    view.error?.let { ResultText(it, etaUi.danger, lines = 5) }
    for (file in view.files) {
        val color = when (file.marker) {
            "+" -> etaUi.success
            "−" -> etaUi.danger
            else -> etaUi.accent
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth().background(color.copy(alpha = .09f), EtaShapes.control)
                .padding(horizontal = 9.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ResultText(file.marker, color)
                ResultText(file.path, ink, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ResultText(text: String, color: Color, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicText(text, modifier, style = TextStyle(color = color, fontSize = 12.sp, lineHeight = 17.sp,
            fontFamily = FontFamily.Monospace), maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CopyResult(details: String) {
    val context = LocalContext.current
    val copy = stringResource(R.string.eta_result_copy)
    var copied by remember(details) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(1500); copied = false }
    }
    EtaIconButton(if (copied) EtaIcon.Check else EtaIcon.Copy, if (copied) stringResource(R.string.widgets_copied) else copy) {
        context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
            val clip = ClipData.newPlainText(copy, details)
            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            clipboard.setPrimaryClip(clip)
            copied = true
        }
    }
}
