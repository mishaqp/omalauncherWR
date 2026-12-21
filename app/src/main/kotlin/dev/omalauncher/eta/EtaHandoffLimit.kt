package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.R

internal fun etaCodexLimitHandoff(
    agent: EtaConsoleAgent?, provider: EtaProviderId?, issue: EtaDiagnosticsIssue?, outcome: EtaRunOutcome,
): Boolean = (agent == EtaConsoleAgent.Codex || agent == null && provider == EtaProviderId.CODEX) &&
    issue == EtaDiagnosticsIssue.RateLimit && (outcome == EtaRunOutcome.Failed || outcome == EtaRunOutcome.Paused)

internal fun etaCodexLimitDraft(
    context: Context, history: List<EtaMessage>, redact: (String) -> String, evidence: List<EtaRecoveryStep>,
): String = etaCodexLimitDraft(history, evidence, redact, context::getString)

internal fun etaCodexLimitDraft(
    history: List<EtaMessage>, evidence: List<EtaRecoveryStep>, redact: (String) -> String, label: (Int) -> String,
): String {
    val window = etaContextWindow(history)
    val rows = window.rows
    val current = etaInterruptedRequest(rows) ?: return ""
    val request = if (etaReferenceContinuation(current.text)) {
        rows.lastOrNull { it.role == "user" && !it.liveClarification && !it.recoveryContinuation && !etaReferenceContinuation(it.text) }
            ?: current
    } else current
    val turn = rows.dropWhile { it !== request }
    val plan = turn.asReversed().firstNotNullOfOrNull { it.turnPlan }
    fun visible(text: String) = redact(etaVisibleReferenceText(text))
    val progress = buildString {
        fun section(title: Int, text: String, limit: Int) {
            val excerpt = visible(text)
            if (excerpt.isBlank()) return
            append("\n\n").append(label(title)).append('\n').append(etaBriefExcerpt(excerpt, limit))
        }
        val followUps = turn.drop(1).filter { it.role == "user" && !it.recoveryContinuation }
        section(R.string.eta_context_goal, followUps.takeLast(3).joinToString("\n") { it.savedRequestText() }, 500)
        fun steps(status: EtaPlanStatus) = plan?.steps.orEmpty().filter { it.status == status }.joinToString("\n") { it.text }
        section(R.string.eta_chat_plan_done, steps(EtaPlanStatus.Done), 300)
        section(R.string.eta_chat_plan_last, steps(EtaPlanStatus.Active), 240)
        section(R.string.eta_chat_plan_next, steps(EtaPlanStatus.Pending), 400)
        val activity = if (evidence.isNotEmpty()) {
            evidence.takeLast(8).joinToString("\n") { step ->
                val paths = step.files.joinToString(", ") { it.path }
                listOf(label(step.status.label()).format(step.name), paths).filter(String::isNotBlank).joinToString(" · ")
            }
        } else {
            turn.flatMap(EtaMessage::journal).takeLast(8).joinToString("\n") { label(it.status.label()).format(it.name) }
        }
        section(R.string.eta_chat_activity_log, activity, 500)
        val lastReply = turn.lastOrNull { it.role == "assistant" && it.text.isNotBlank() }
        section(R.string.eta_context_recent, lastReply?.text.orEmpty(), 440)
        section(R.string.eta_handoff_chat_files, turn.flatMap(EtaMessage::attachmentNames).distinct().joinToString(", "), 180)
        section(R.string.eta_context_brief, window.brief.orEmpty(), 330)
    }
    val prefix = label(R.string.eta_console_continue_prompt) + "\n\n" + label(R.string.eta_context_goal) + "\n"
    val used = prefix.codePointCount(0, prefix.length) + progress.codePointCount(0, progress.length)
    val room = (ETA_CONTEXT_BRIEF_LIMIT - used).coerceAtLeast(600)
    return (prefix + etaBriefExcerpt(visible(request.savedRequestText()), room) + progress).etaPromptPrefix().trim()
}
