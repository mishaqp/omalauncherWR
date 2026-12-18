package dev.omalauncher.eta

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.widgets.lang.sha256Hex

internal data class EtaAppGrant(val owner: String, val pkg: String, val install: String) {
    val key get() = "app.$owner.$pkg"

    fun matches(saved: String?) = install.isNotBlank() && install == saved
}

internal fun etaMayRememberScreen(tool: String, action: String?, windowCapture: Boolean): Boolean = when (tool) {
    ANDROID_READ -> true
    ANDROID_IMAGE -> windowCapture
    ANDROID_ACTION -> action in setOf("tap", "hold", "scroll", "swipe", "type", "fill", "key", "set", "zoom", "back")
    else -> false
}

internal fun etaEffectiveAccess(saved: EtaAccessGrant, temporary: EtaAccessGrant?, blocked: Boolean, agentRoot: Boolean) = when {
    blocked -> EtaAccessGrant()
    temporary != null -> temporary
    agentRoot && saved.mode == EtaAccessMode.Default -> EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
    else -> saved
}

internal fun EtaConfig.rootOwner(): String? {
    if (model.isBlank() || provider == EtaProviderId.CODEX &&
        (codex == null || codex.accountId.isBlank() && codex.subject.isBlank())) return null
    if (provider == EtaProviderId.CUSTOM && baseUrl.isNullOrBlank()) return null
    return conversationKey.etaRecipient()?.let { sha256Hex(it.toByteArray()) }
}

internal fun EtaChatModel.apiRootOwner(): String? {
    if (consoleAgent != null || taskEntry.target != null || profileMissing) return null
    return config?.rootOwner()
}

internal class EtaDeviceAccess(private val context: Context) {
    private val prefs = context.getSharedPreferences("eta-device-grants-v1", Context.MODE_PRIVATE)
    private var roots by mutableStateOf(prefs.getStringSet("agents", null).orEmpty().toSet())
    var revision by mutableLongStateOf(0L)
        private set

    private var api by mutableStateOf(prefs.getStringSet("api", null).orEmpty().associateWith(::EtaRootPermit))
    val apiOwners get() = api.keys

    fun apiRoot(owner: String?) = owner?.let(api::get)?.takeIf { it.valid }

    fun setApiRoot(owner: String, value: Boolean) {
        val old = api[owner]
        if (value == (old != null)) return
        old?.revoke()
        api = if (value) api + (owner to EtaRootPermit(owner)) else api - owner
        prefs.edit { putStringSet("api", api.keys.toSet()) }
        if (old != null) EtaTasks.active.map { it.model }.filter { it.activeApiRoot === old }.forEach { it.cancel() }
    }

    fun root(agent: EtaConsoleAgent) = agent.bin in roots

    fun setRoot(agent: EtaConsoleAgent, value: Boolean) {
        if (root(agent) == value) return
        val inherited = if (value) emptyList() else EtaTasks.active.map { it.model }.filter {
            it.consoleAgent == agent && it.inheritsRoot
        }
        roots = if (value) roots + agent.bin else roots - agent.bin
        prefs.edit { putStringSet("agents", roots) }
        inherited.forEach { it.cancel() }
    }

    fun identify(owner: String, pkg: String): EtaAppGrant? = runCatching {
        val launcher = context.getSystemService(LauncherApps::class.java) ?: return null
        if (launcher.profiles.any { it != Process.myUserHandle() && launcher.isPackageEnabled(pkg, it) }) return null
        val info = context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val uid = info.applicationInfo?.uid ?: return null
        val signers = info.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: return null
        val digest = signers.map { sha256Hex(it.toByteArray()) }.sorted().joinToString(".")
        EtaAppGrant(owner, pkg, "$uid:${info.firstInstallTime}:$digest")
    }.getOrNull()

    fun granted(app: EtaAppGrant) = app.matches(prefs.getString(app.key, null))

    fun remember(app: EtaAppGrant) {
        prefs.edit { putString(app.key, app.install) }
        revision++
    }

    fun packages(owner: String): List<String> {
        val prefix = "app.$owner."
        return prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.sorted()
    }

    fun revoke(owner: String, pkg: String) {
        prefs.edit { remove("app.$owner.$pkg") }
        revision++
    }

    fun forgetApps() {
        prefs.edit { prefs.all.keys.filter { it.startsWith("app.") }.forEach { remove(it) } }
        revision++
    }
}
