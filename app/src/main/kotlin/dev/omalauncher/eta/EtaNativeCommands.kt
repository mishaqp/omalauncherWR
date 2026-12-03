package dev.omalauncher.eta

import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.widgets.FaceFrame
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.util.UUID

internal fun JSONObject.only(vararg names: String) = keys().asSequence().all { it in names }

private fun JSONObject.integer(name: String): Int? {
    val value = opt(name) as? Number ?: return null
    val asDouble = value.toDouble()
    return asDouble.toInt().takeIf { it.toDouble() == asDouble }
}

internal fun etaError(text: String) = EtaToolResult(text, isError = true)

internal fun Answer.etaResult(): EtaToolResult =
    if (this is Answer.Ok) EtaToolResult(text.substringAfter('\n', "ok")) else etaError(text)

internal suspend fun etaMoveKwgt(
    args: JSONObject,
    target: String?,
    native: suspend (List<String>) -> Answer,
): EtaToolResult {
    if (!args.only("id", "grid", "frame")) return etaError("Unexpected KWGT argument.")
    val id = args.integer("id")?.takeIf { it > 0 } ?: return etaError("Use the existing positive KWGT ID from launcher_state.")
    if (target != null && target != "kwgt:$id") return etaError("That ID does not match the widget selected for this chat.")
    if (args.has("grid") == args.has("frame")) return etaError("Supply exactly one placement: grid or frame.")
    val command: String
    val placement: List<String>
    if (args.has("grid")) {
        val grid = args.optJSONObject("grid") ?: return etaError("Expected grid columns, rows, x and y.")
        val keys = listOf("columns", "rows", "x", "y")
        if (!grid.only(*keys.toTypedArray())) return etaError("Unexpected grid placement field.")
        val values = keys.map { grid.integer(it) ?: return etaError("Grid dimensions and offsets must be integers.") }
        val (w, h, x, y) = values
        if (w <= 0 || h <= 0 || x !in 0..Int.MAX_VALUE - w || y !in 0..Int.MAX_VALUE - h) {
            return etaError("Grid sizes must be positive and offsets nonnegative.")
        }
        command = "layout"
        placement = values.map(Int::toString)
    } else {
        val frame = args.optJSONObject("frame") ?: return etaError("Expected free-frame width, height, left and top.")
        val keys = listOf("width", "height", "left", "top")
        if (!frame.only(*keys.toTypedArray())) return etaError("Unexpected frame placement field.")
        val words = keys.map { frame.opt(it) as? String ?: return etaError("All four frame fields must be strings.") }
        if (FaceFrame.parse(words) == null) return etaError("Invalid face placement. Example: 80%, 88dp, center, bottom-16dp.")
        command = "layout-free"
        placement = words
    }
    val draft = native(listOf("edit", id.toString()))
    if (draft !is Answer.Ok) return draft.etaResult()
    val token = runCatching { JSONObject(draft.text.substringAfter('\n')).getString("draftId") }.getOrNull()
    if (token == null || runCatching { UUID.fromString(token).toString() }.getOrNull() != token) return etaError("KWGT did not return a valid edit draft.")
    currentCoroutineContext().ensureActive()
    return native(listOf(command, token) + placement).etaResult()
}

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
