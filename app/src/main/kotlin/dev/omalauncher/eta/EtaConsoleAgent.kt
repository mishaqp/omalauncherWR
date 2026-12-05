package dev.omalauncher.eta

import dev.omalauncher.R

internal enum class EtaConsoleAgent(val bin: String, val label: String, val title: Int, val icon: Int) {
    Codex("codex", "Codex", R.string.eta_console_codex, R.drawable.agent_codex),
    Qwen("qwen", "Qwen", R.string.eta_console_qwen, R.drawable.agent_qwen);

    fun validThreadId(value: String): Boolean = etaLocalCodexThreadIdValid(value)

    val acceptsImages: Boolean get() = true
}
