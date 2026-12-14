package dev.omalauncher.eta

import dev.omalauncher.linux.shellQuote
import org.json.JSONObject

internal fun JSONObject.only(vararg names: String) = keys().asSequence().all { it in names }

internal fun etaError(text: String) = EtaToolResult(text, isError = true)

private val etaBasicReadCommands = setOf("pwd", "id -u", "whoami", "uname -m", "ls", "ls -l", "ls -a", "ls -la")

internal fun etaBasicReadCommand(command: String?): Boolean =
    command != null && command.removePrefix("/usr/bin/") in etaBasicReadCommands

private val packageName = Regex("[a-z0-9@_+][a-z0-9@._+-]{0,127}")

internal fun etaPackageInstallCommand(name: String): String? {
    if (!packageName.matches(name)) return null
    return """
        name=${shellQuote(name)}
        for repo in core extra alarm; do
            if /usr/bin/pacman -Si -- "${'$'}repo/${'$'}name" >/dev/null 2>&1; then
                /usr/bin/pacman -S --needed --noconfirm -- "${'$'}repo/${'$'}name" </dev/null || exit 1
                exec /usr/bin/pacman -Q -- "${'$'}name"
            fi
        done
        exit 78
    """.trimIndent()
}
