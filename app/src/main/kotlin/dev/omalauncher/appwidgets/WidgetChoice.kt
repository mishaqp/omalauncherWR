package dev.omalauncher.appwidgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Process
import android.os.UserManager

internal data class WidgetChoice(
    val info: AppWidgetProviderInfo,
    val profile: Long,
    val app: String,
    val title: String,
) {
    val provider = info.provider.flattenToString()
    val key = "$profile:$provider"
}

internal fun androidWidgetChoices(context: Context, personalOnly: Boolean = false): List<WidgetChoice> {
    val manager = context.getSystemService(AppWidgetManager::class.java) ?: return emptyList()
    val users = context.getSystemService(UserManager::class.java)
    val pm = context.packageManager
    val profiles = if (personalOnly) listOf(Process.myUserHandle()) else runCatching { users.userProfiles }.getOrElse { listOf(Process.myUserHandle()) }
    return profiles.flatMap { user ->
        val serial = runCatching {
            users.getSerialNumberForUser(user).takeIf { it >= 0 && users.isUserUnlocked(user) && !users.isQuietModeEnabled(user) }
        }.getOrNull() ?: return@flatMap emptyList()
        val providers = runCatching { manager.getInstalledProvidersForProfile(user) }.getOrNull().orEmpty()
        providers.mapNotNull { info ->
            if (info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN == 0 ||
                info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER != 0
            ) return@mapNotNull null
            val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrNull() ?: info.provider.packageName
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull() ?: app
            val profileApp = if (user == Process.myUserHandle()) app else runCatching { pm.getUserBadgedLabel(app, user).toString() }.getOrNull() ?: return@mapNotNull null
            WidgetChoice(info, serial, profileApp, label)
        }
    }.distinctBy { it.key }.sortedWith(compareBy({ it.app.lowercase() }, { it.title.lowercase() }))
}
