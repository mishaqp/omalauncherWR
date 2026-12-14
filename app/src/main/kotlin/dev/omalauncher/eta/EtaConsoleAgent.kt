package dev.omalauncher.eta

import dev.omalauncher.R

private val openCodeSessionId = Regex("ses_[0-9a-f]{12}[A-Za-z0-9]{14}")

internal enum class EtaConsoleAgent(val bin: String, val label: String, val title: Int, val icon: Int) {
    Codex("codex", "Codex", R.string.eta_console_codex, R.drawable.agent_codex),
    Qwen("qwen", "Qwen", R.string.eta_console_qwen, R.drawable.agent_qwen),
    OpenCode("opencode", "OpenCode", R.string.eta_console_opencode, R.drawable.agent_opencode);

    fun validThreadId(value: String): Boolean = when (this) {
        OpenCode -> openCodeSessionId.matches(value)
        Codex, Qwen -> etaLocalCodexThreadIdValid(value)
    }

    val supportsNoTools: Boolean get() = this != OpenCode

    val acceptsImages: Boolean get() = true
}
