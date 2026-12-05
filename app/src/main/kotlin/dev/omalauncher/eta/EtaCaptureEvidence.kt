package dev.omalauncher.eta

import dev.omalauncher.linux.Proot
import dev.omalauncher.widgets.KWGT_CAPTURE_SAMPLES
import dev.omalauncher.widgets.KwgtCaptureImage
import org.json.JSONObject
import org.json.JSONTokener

private val captureVerb = Regex("""(?:^|[\s/"'`])omalauncher\s+kwgt\s+capture(?=\s|$)""")
private val captureObject = Regex("""(?m)(?:^|(?:Output|stdout):)\s*(\{)""")
private val captureDirectory = Regex("omalauncher-kwgt-live-[a-zA-Z0-9-]{1,48}")
internal const val ETA_CAPTURE_IMAGE_BYTES = 16L * 1024 * 1024
internal const val ETA_CAPTURE_IMAGE_EDGE = 1600

internal data class EtaCaptureArtifact(val set: String, val kind: KwgtCaptureImage, val width: Int, val height: Int, val bytes: Long)

internal data class EtaCaptureEvidence(
    val set: String, val screen: String, val page: Int, val id: Int?, val face: String?, val label: String?,
    val atMs: Long, val observed: Int, val planned: Int, val images: List<EtaCaptureArtifact>,
) {
    val closeUp get() = images.firstOrNull { it.kind == KwgtCaptureImage.Widget } ?: images.first { it.kind == KwgtCaptureImage.Home }

    fun canCompareTo(after: EtaCaptureEvidence) =
        label == "before" && after.label == "after" && set != after.set && after.atMs >= atMs && screen == after.screen &&
            if (id != null) id == after.id else after.id == null && (if (face != null) face == after.face else page == after.page && after.face == null)
}

internal fun etaCaptureConversationTarget(title: String): String? {
    val match = captureVerb.find(title) ?: return null
    return title.substring(match.range.last + 1).trimStart().takeWhile { !it.isWhitespace() && it !in "`'\"" }
        .take(128).ifEmpty { "current" }
}

internal fun etaCompactModelName(id: String): String {
    val suffix = id.lastIndexOf('(')
    return if (suffix > 0 && id.endsWith(')')) id.take(suffix).trimEnd() else id
}

internal fun etaCaptureEvidence(command: String?, output: String?): EtaCaptureEvidence? {
    if (command == null || !captureVerb.containsMatchIn(command) || output == null || output.length !in 2..64 * 1024) return null
    return captureObject.findAll(output).take(8).mapNotNull { match ->
        runCatching {
            val start = checkNotNull(match.groups[1]).range.first
            readEtaCaptureEvidence(JSONTokener(output.substring(start)).nextValue() as JSONObject)
        }.getOrNull()
    }.lastOrNull()
}

private fun readEtaCaptureEvidence(raw: JSONObject): EtaCaptureEvidence? {
    if (raw.optString("source") != "launcher_window") return null
    val still = when (raw.optString("mode")) {
        "still" -> true
        "series" -> false
        else -> return null
    }
    val screen = raw.optString("screen").takeIf { it.length in 1..24 && it.all { c -> c.isLetterOrDigit() || c in "_-" } } ?: return null
    val page = raw.getInt("page")
    val id = if (raw.isNull("id")) null else raw.optInt("id").takeIf { it > 0 } ?: return null
    val at = raw.optLong("capturedAtEpochMs").takeIf { it > 0 } ?: return null
    val planned = if (still) 1 else raw.optInt("plannedSamples").takeIf { it == KWGT_CAPTURE_SAMPLES } ?: return null
    val observed = if (still) 1 else raw.optJSONArray("samples")?.length()?.takeIf { it in 2..planned } ?: return null
    if (!still && raw.optInt("missedSamples", -1) != planned - observed) return null
    if (raw.optString("captureStatus") != (if (planned == observed) "complete" else "partial")) return null
    val images = raw.optJSONObject("images") ?: return null
    val kinds = listOf(KwgtCaptureImage.Home) + listOfNotNull(
        KwgtCaptureImage.Widget.takeIf { id != null }, KwgtCaptureImage.Series.takeUnless { still },
    )
    var set: String? = null
    val artifacts = kinds.map { kind ->
        val image = images.optJSONObject(kind.key) ?: return null
        val path = image.optString("path")
        val parent = path.removePrefix("${Proot.GUEST_RUNTIME_DIR}/").substringBefore('/')
        if (!captureDirectory.matches(parent) || path != "${Proot.GUEST_RUNTIME_DIR}/$parent/${kind.filename}" ||
            set?.let { it != parent } == true
        ) return null
        set = parent
        val width = image.optInt("widthPx").takeIf { it in 1..ETA_CAPTURE_IMAGE_EDGE } ?: return null
        val height = image.optInt("heightPx").takeIf { it in 1..ETA_CAPTURE_IMAGE_EDGE } ?: return null
        val bytes = image.optLong("bytes").takeIf { it in 57..ETA_CAPTURE_IMAGE_BYTES } ?: return null
        EtaCaptureArtifact(parent, kind, width, height, bytes)
    }
    val face = raw.optString("face").takeIf { it.length in 5..124 && it.endsWith(".owl", true) && it.none { c -> c.isISOControl() || c in "/\\" } }
    val label = raw.optString("label").takeIf { it in setOf("before", "after") }
    return EtaCaptureEvidence(set ?: return null, screen, page, id, face, label, at, observed, planned, artifacts)
}

internal fun isEtaCaptureSet(value: String) = captureDirectory.matches(value)
