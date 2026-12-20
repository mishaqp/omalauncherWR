package dev.omalauncher.eta

import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.WidgetItem
import org.json.JSONObject

private const val MAX_WAIT = 86_400_000L

internal fun etaRetryTargets(
    screen: String, active: Int, pages: List<Int>, identities: Map<Int, String>,
    items: (Int) -> List<HomeItem>, cell: (String) -> Cell?,
): String = etaPersonalDigest(buildString {
    fun part(value: String) {
        append(value.length).append(':').append(value)
    }
    part(screen)
    append('/').append(active)
    for (page in pages) {
        append('/').append(page).append('=')
        part(identities[page].orEmpty())
        for (item in items(page).sortedBy { it.key }) {
            part(item.key)
            val box = cell(item.key)
            if (box != null) append('@').append(box.x).append(',').append(box.y).append(',').append(box.w).append(',').append(box.h)
            if (item is WidgetItem) {
                append('@').append(item.spec.stamp).append(':').append(item.isFace)
                part(item.spec.name)
            }
            append(';')
        }
    }
})

internal data class EtaDeferredRetry(val epoch: String, val request: String, val started: Long, val retryAt: Long, val desk: String? = null) {
    fun json() = JSONObject().put("epoch", epoch).put("request", request).put("started", started).put("retryAt", retryAt)
        .put("desk", desk)

    fun permitsDispatch(currentEpoch: String?, page: String?, foreground: Boolean, privileged: Boolean,
        locked: Boolean, now: Long) = currentEpoch == epoch && desk != null && page == desk && foreground &&
        !privileged && !locked && validAt(now) && now >= retryAt

    fun validAt(now: Long) = now >= started && now - started <= MAX_WAIT

    companion object {
        fun read(row: JSONObject?): EtaDeferredRetry? {
            if (row == null) return null
            val epoch = row.opt("epoch") as? String ?: return null
            val request = row.opt("request") as? String ?: return null
            val started = row.optLong("started", -1)
            val retryAt = row.optLong("retryAt", -1)
            if (!etaConversationIdValid(epoch) || epoch == "legacy" || !etaConversationIdValid(request) ||
                request == "legacy" || started <= 0 || retryAt <= started || retryAt - started > MAX_WAIT) return null
            return EtaDeferredRetry(epoch, request, started, retryAt, row.opt("desk") as? String)
        }
    }
}

internal fun EtaHistorySnapshot.retryRequest(token: EtaDeferredRetry, epoch: String?, profile: String?, now: Long) =
    if (allowsRetry(token, epoch, profile, now)) messages.last() else null

internal fun EtaHistorySnapshot.allowsRetry(token: EtaDeferredRetry, epoch: String?, profile: String?, now: Long): Boolean {
    if (retry != token || token.epoch != epoch || !token.validAt(now) || now < token.retryAt ||
        revision == null || !inFlight || localCodex != null || lastStep != null || codexNetworkInterrupted ||
        profile.etaRecipient() == null || profileKey != profile) return false
    val row = messages.lastOrNull() ?: return false
    return row.role == "user" && row.requestId == token.request && row.text.isNotBlank() &&
        row.providerProfileKey == profile && !row.liveClarification && !row.recoveryContinuation && row.turnPlan == null &&
        row.quote == null && row.attachmentNames.isEmpty() && row.imageAttachmentNames.isEmpty() && row.imageSetId == null
}
