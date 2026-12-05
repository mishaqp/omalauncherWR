package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool

internal enum class KustomProduct(val key: String, val packageName: String, val launcherIntegration: String) {
    WIDGET("kwgt", KwgtWidgets.PACKAGE, "native_widget"),
    LIVE_WALLPAPER("klwp", "org.kustom.wallpaper", "discovery_only"),
    LOCKSCREEN("klck", "org.kustom.lockscreen", "discovery_only"),
    WATCHFACE("kwch", "org.kustom.watchface", "discovery_only"),
    BOOSTER("kbooster", "org.kustom.booster", "data_companion"),
}

internal enum class KustomPackageState(val key: String) {
    ENABLED("enabled"), DISABLED("disabled"), NOT_FOUND("not_found"), UNKNOWN("unknown"),
}

internal data class KustomInstallation(val state: KustomPackageState, val versionName: String? = null, val versionCode: Long? = null)

internal data class KustomWidgetCapabilities(
    val homeProvider: Boolean,
    val presetLoader: Boolean,
    val infoAuthority: String?,
    val homeLayoutReady: Boolean,
    val notificationListenerListed: Boolean?,
)

internal fun kwgtNotificationListenerListed(setting: String?): Boolean? = setting?.split(':')?.any { entry ->
    entry.substringBefore('/', "") == KustomProduct.WIDGET.packageName && entry.substringAfter('/', "").isNotBlank()
}

internal fun kustomCapabilitiesReport(packages: Map<KustomProduct, KustomInstallation>, widget: KustomWidgetCapabilities): Obj {
    val kwgtState = packages[KustomProduct.WIDGET]?.state
    val homeAvailable = widget.homeLayoutReady && kwgtState !in setOf(KustomPackageState.DISABLED, KustomPackageState.NOT_FOUND)
    val placementAvailable = widget.homeProvider && widget.presetLoader && homeAvailable
    val providerAvailable = widget.infoAuthority != null && homeAvailable
    return Obj(mapOf(
        "scope" to Str("current_android_profile"),
        "transport" to Str("android_widget"),
        "remoteEditorRequired" to bool(false),
        "products" to Obj(KustomProduct.entries.associate { product ->
            val installed = packages[product] ?: KustomInstallation(KustomPackageState.UNKNOWN)
            product.key to Obj(mapOf(
                "package" to Str(product.packageName),
                "state" to Str(installed.state.key),
                "versionName" to (installed.versionName?.let(::Str) ?: Null),
                "versionCode" to (installed.versionCode?.let { Num(it.toDouble()) } ?: Null),
                "launcherIntegration" to Str(product.launcherIntegration),
            ))
        }),
        "widget" to Obj(mapOf(
            "homeProviderDetected" to bool(widget.homeProvider),
            "externalPresetLoaderDetected" to bool(widget.presetLoader),
            "infoProviderAuthority" to (widget.infoAuthority?.let(::Str) ?: Null),
            "homeLayoutReady" to bool(widget.homeLayoutReady),
            "acceptedPresetFormats" to Lst(KwgtDraft.SUPPORTED_FORMATS.map { Num(it.toDouble()) }),
            "minimumFlowPresetFormat" to Num(KwgtDraft.FLOW_FORMAT.toDouble()),
            "draftCheckAvailable" to bool(true),
            "canAttemptPlacement" to bool(placementAvailable),
            "canAttemptInspection" to bool(providerAvailable),
            "canAttemptPreview" to bool(providerAvailable),
            "previewPixelsVerified" to bool(false),
            "canAttemptLiveCapture" to bool(widget.homeLayoutReady),
            "notificationListenerListed" to (widget.notificationListenerListed?.let(::bool) ?: Null),
            "bindAndLicenseChecks" to Str("not_performed"),
        )),
        "requirements" to Obj(mapOf(
            "placement" to Lst(listOf("Kustom initial setup and external preset loading", "Android widget bind approval if it has not been granted").map(::Str)),
            "inspection" to Lst(listOf("bound KWGT ID on the active screen", "Kustom must answer the provider query").map(::Str)),
            "preview" to Lst(listOf("bound, confirmed launcher-created preset", "Kustom must return a thumbnail, which may be cached").map(::Str)),
            "capture" to Lst(listOf("focused and settled Omalauncher Home", "selected KWGT ID, if any, must be fully visible",
                "launcher window pixels, not the Kustom thumbnail or system overlays").map(::Str)),
            "musicAndNotifications" to Lst(listOf("notification access granted to Kustom Widget, not to Omalauncher", "active media session for live player data").map(::Str)),
            "weather" to Lst(listOf("Kustom weather source and a valid weather location").map(::Str)),
            "calendar" to Lst(listOf("Kustom calendar access and events on that calendar").map(::Str)),
            "fitness" to Lst(listOf("data and permissions on a compatible fitness source", "Google Play builds may require the Kustom Booster companion").map(::Str)),
        )),
    ))
}
