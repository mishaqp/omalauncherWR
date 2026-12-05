package dev.omalauncher.eta

import dev.omalauncher.R

internal enum class EtaConsoleAgent(val bin: String, val title: Int, val icon: Int) {
    Codex("codex", R.string.eta_console_codex, R.drawable.agent_codex),
    Qwen("qwen", R.string.eta_console_qwen, R.drawable.agent_qwen);

    fun validThreadId(value: String): Boolean = etaLocalCodexThreadIdValid(value)

    val acceptsImages: Boolean get() = true
}
