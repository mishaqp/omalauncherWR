package dev.omalauncher.eta

import dev.omalauncher.Runtime
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.shellQuote

private const val LOCK_DIRECTORY = "${EtaWorkspace.HOME}/.local/state/omalauncher/eta-codex-locks"

internal fun etaOpenCodeArgv(mode: EtaAccessMode): List<String> {
    if (mode == EtaAccessMode.ReadOnly) throw EtaLocalCodexFailure("permission_unavailable")
    return listOf(EtaConsoleAgent.OpenCode.bin, "acp")
}

internal fun etaLockedCodexCommand(conversationId: String, workspace: String, argv: List<String>): String =
    etaLockedAgentCommand(conversationId, workspace, EtaConsoleAgent.Codex, argv)

internal fun etaLockedAgentCommand(conversationId: String, workspace: String, agent: EtaConsoleAgent, argv: List<String>): String {
    require(conversationId == "legacy" || EtaConsoleAgent.Codex.validThreadId(conversationId)) { "Invalid Eta conversation ID." }
    require(EtaWorkspace.valid(workspace)) { "Use a valid absolute path inside Arch." }
    require(argv.firstOrNull() == agent.bin && argv.none { '\u0000' in it }) { "Expected an installed agent command." }
    val lock = shellQuote("$LOCK_DIRECTORY/$conversationId.lock")
    val command = argv.joinToString(" ", transform = ::shellQuote)
    return """
        cd -- ${shellQuote(workspace)} || exit 72
        command -v ${agent.bin} >/dev/null || { printf '%s\n' '${agent.bin} is not installed in Arch.' >&2; exit 127; }
        test -x /usr/bin/flock || { printf '%s\n' 'Arch flock is unavailable.' >&2; exit 73; }
        (umask 077; mkdir -p -- ${shellQuote(LOCK_DIRECTORY)}) || exit 73
        exec /usr/bin/flock -n -E 75 -o -- $lock $command
    """.trimIndent()
}

internal fun etaConsoleTerminalCommand(
    conversationId: String,
    workspace: String?,
    agent: EtaConsoleAgent,
    threadId: String?,
): String {
    require(threadId == null || agent.validThreadId(threadId)) { "Invalid local agent session ID." }
    val resumeFlag = when (agent) {
        EtaConsoleAgent.Codex -> "resume"
        EtaConsoleAgent.Qwen -> "--resume"
        EtaConsoleAgent.OpenCode -> "--session"
    }
    val args = if (threadId == null) listOf(agent.bin) else listOf(agent.bin, resumeFlag, threadId)
    val locked = etaLockedAgentCommand(conversationId, workspace ?: EtaWorkspace.HOME, agent, args)
    val reportExit = """
        result=$?
        if [ "${'$'}result" -eq 75 ]; then printf '%s\n' 'This Eta chat is already in use.' >&2; fi
        if [ "${'$'}result" -ne 0 ] && [ -t 0 ]; then
            printf '\n%s exited with status %s. Press Enter to close.\n' '${agent.bin}' "${'$'}result" >&2
            IFS= read -r reply
        fi
        exit "${'$'}result"
    """.trimIndent()
    return "(\n$locked\n)\n$reportExit"
}

internal fun Runtime.openEtaConsoleTerminal(conversationId: String, workspace: String?, agent: EtaConsoleAgent, threadId: String?) {
    val command = etaConsoleTerminalCommand(conversationId, workspace, agent, threadId)
    val profile = AGENTS.first { it.bin == agent.bin }
    terminal(command, profile.name, profile)
}
