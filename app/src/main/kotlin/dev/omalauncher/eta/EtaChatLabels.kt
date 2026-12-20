package dev.omalauncher.eta

import androidx.annotation.StringRes
import dev.omalauncher.R

private val captureVerb = Regex("""(?:^|[\s/"'`])omalauncher\s+kwgt\s+capture(?=\s|$)""")

internal fun etaCaptureConversationTarget(title: String): String? {
    val match = captureVerb.find(title) ?: return null
    return title.substring(match.range.last + 1).trimStart().takeWhile { !it.isWhitespace() && it !in "`'\"" }
        .take(128).ifEmpty { "current" }
}

internal fun etaCompactModelName(id: String): String {
    val suffix = id.lastIndexOf('(')
    return if (suffix > 0 && id.endsWith(')')) id.take(suffix).trimEnd() else id
}

private fun EtaToolCard.cliCategory(): EtaToolCategory? {
    if (name != "commandExecution" && name != "mcpToolCall") return null
    return etaStoredToolCategory(text)
}

internal fun EtaToolCard.activityOutput(): String? {
    if (name == "commandExecution" || cliCategory() != null) return null
    return text?.takeIf(String::isNotBlank)
}

@StringRes
internal fun EtaToolCard.activityLabel(): Int {
    when (name) {
        "webSearch" -> return R.string.eta_chat_tool_search
        "imageView", "viewImage" -> return R.string.eta_activity_image
        "android_list_apps", "arch_list_apps" -> return R.string.eta_activity_apps
        "android_open_app", "arch_open_app" -> return R.string.eta_activity_app
        ETA_PLAN -> return R.string.eta_control_plan
        ETA_LOAD_TOOLS -> return R.string.eta_opt_tools
        ETA_RECALL -> return R.string.eta_recall
        ANDROID_ROOT_RUN -> return R.string.eta_device_root
        ANDROID_READ -> return R.string.eta_screen_read
        ANDROID_IMAGE -> return R.string.eta_screen_image
        ANDROID_ACTION -> return R.string.eta_screen_control
        "home_capture" -> return R.string.eta_chat_live_capture
        "workspace_change", "workspace_state", "launcher_state" -> return R.string.eta_activity_launcher
    }
    return (category ?: cliCategory() ?: etaApiToolCategory(name).category).activityLabel()
}

@StringRes
internal fun EtaToolCategory.activityLabel(): Int = when (this) {
    EtaToolCategory.Read -> R.string.eta_activity_read
    EtaToolCategory.Search -> R.string.eta_activity_search
    EtaToolCategory.ListFiles -> R.string.eta_activity_list
    EtaToolCategory.Verify -> R.string.eta_activity_verify
    EtaToolCategory.Write -> R.string.eta_chat_tool_files
    EtaToolCategory.Preview -> R.string.eta_activity_preview
    EtaToolCategory.Install -> R.string.eta_activity_install
    EtaToolCategory.Docs -> R.string.eta_activity_docs
    EtaToolCategory.Command -> R.string.eta_chat_tool_command
    EtaToolCategory.Other -> R.string.eta_activity_other
}

internal data class EtaActivityGroup(@StringRes val label: Int, val status: EtaToolStatus, val count: Int)

internal fun etaCompactActivity(cards: List<EtaToolCard>): List<EtaActivityGroup> =
    if (cards.size <= 3) emptyList() else etaActivityGroups(cards.asReversed()).take(3)

internal fun etaActivityGroups(cards: List<EtaToolCard>): List<EtaActivityGroup> =
    cards.groupingBy { it.activityLabel() to it.status }.eachCount().map { (key, count) ->
        EtaActivityGroup(key.first, key.second, count)
    }.sortedBy {
        when (it.status) {
            EtaToolStatus.Running -> 0
            EtaToolStatus.Failed -> 1
            EtaToolStatus.Stopped, EtaToolStatus.PackageMayContinue -> 2
            EtaToolStatus.Done -> 3
        }
    }
