package dev.omalauncher.system

import kotlinx.coroutines.delay

internal enum class Saver { BATTERY, DATA }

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
    private val execute: (SaverCommand) -> String?,
) {
    fun checkData(): Boolean? {
        if (!allowed()) return null
        val status = execute(SaverCommand.DATA_STATUS) ?: return null
        if (!allowed()) return null
        return when (status.trim()) {
            "Restrict background status: enabled" -> true
            "Restrict background status: disabled" -> false
            else -> null
        }
    }

    suspend fun change(saver: Saver, target: Boolean): Boolean {
        if (!allowed()) return false
        val current = if (saver == Saver.BATTERY) battery() else checkData()
        if (current == null || !allowed()) return false
        if (current == target) return true
        val command = when (saver) {
            Saver.BATTERY -> if (target) SaverCommand.BATTERY_ON else SaverCommand.BATTERY_OFF
            Saver.DATA -> if (target) SaverCommand.DATA_ON else SaverCommand.DATA_OFF
        }
        if (execute(command) == null) return false
        if (saver == Saver.DATA) return checkData() == target
        repeat(8) {
            if (!allowed()) return false
            if (battery() == target) return true
            delay(250)
        }
        return false
    }
}
