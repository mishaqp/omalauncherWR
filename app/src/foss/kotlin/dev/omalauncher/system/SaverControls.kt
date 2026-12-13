package dev.omalauncher.system

import kotlinx.coroutines.delay

internal enum class Saver { BATTERY, DATA }

internal data class SaverChange(val state: Boolean?, val ok: Boolean)

internal enum class SaverCommand(val command: String) {
    BATTERY_ON("/system/bin/cmd power set-mode 1"),
    BATTERY_OFF("/system/bin/cmd power set-mode 0"),
    DATA_STATUS("/system/bin/cmd netpolicy get restrict-background"),
    DATA_ON("/system/bin/cmd netpolicy set restrict-background true"),
    DATA_OFF("/system/bin/cmd netpolicy set restrict-background false"),
}

internal class SaverControls(
    private val allowed: () -> Boolean,
    private val battery: () -> Boolean?,
    private val execute: suspend (SaverCommand) -> String?,
) {
    suspend fun check(saver: Saver): Boolean? {
        if (!allowed()) return null
        val state = when (saver) {
            Saver.BATTERY -> battery()
            Saver.DATA -> when (execute(SaverCommand.DATA_STATUS)?.trim()) {
                "Restrict background status: enabled" -> true
                "Restrict background status: disabled" -> false
                else -> null
            }
        }
        return state.takeIf { allowed() }
    }

    suspend fun change(saver: Saver, target: Boolean): SaverChange {
        val current = check(saver) ?: return SaverChange(null, false)
        if (current == target) return SaverChange(current, true)
        val command = when (saver) {
            Saver.BATTERY -> if (target) SaverCommand.BATTERY_ON else SaverCommand.BATTERY_OFF
            Saver.DATA -> if (target) SaverCommand.DATA_ON else SaverCommand.DATA_OFF
        }
        if (!allowed()) return SaverChange(null, false)
        val sent = execute(command) != null
        var state = check(saver)
        if (saver == Saver.BATTERY && sent) {
            for (attempt in 1..8) {
                if (state == target || !allowed()) break
                delay(250)
                state = check(saver)
            }
        }
        return SaverChange(state, sent && state == target)
    }
}
