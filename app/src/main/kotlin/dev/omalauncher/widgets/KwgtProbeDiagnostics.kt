package dev.omalauncher.widgets

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun kwgtProbeRootDiagnostic(context: Context): Obj = withContext(Dispatchers.IO) {
    val authority = "dev.omalauncher.personal.roothelper.diagnostics"
    val helper = "dev.omalauncher.personal.roothelper"
    fun state(value: String) = Obj(mapOf("state" to Str(value)))
    val pm = context.packageManager
    val provider = pm.resolveContentProvider(authority, 0) ?: return@withContext state("not_installed")
    if (provider.packageName != helper || provider.name != "dev.omalauncher.roothelper.RootHelperProvider" ||
        provider.applicationInfo.uid == context.applicationInfo.uid ||
        pm.checkSignatures(context.packageName, helper) != PackageManager.SIGNATURE_MATCH
    ) return@withContext state("untrusted")
    val uri = Uri.parse("content://$authority")
    fun call(method: String): Bundle? = runCatching { context.contentResolver.call(uri, method, null, null) }.getOrNull()
    val before = call("status") ?: return@withContext state("status_unavailable")
    val automatic = before.getBoolean("automatic")
    val canRun = automatic && context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false
    val requested = if (canRun) call("diagnose") else null
    val id = requested?.getString("id")
    val latest = if (id != null && requested.getString("state") == "running") withTimeoutOrNull(3_500L) {
        while (true) {
            delay(300)
            val now = call("status") ?: break
            if (now.getString("id") != id) break
            if (now.getString("state") != "running") return@withTimeoutOrNull now
        }
        null
    } else null
    val received = latest ?: requested ?: before
    Obj(buildMap {
        put("state", Str(received.getString("state") ?: "unknown"))
        put("automatic", bool(automatic))
        put("requested", bool(requested != null))
        received.getString("lastState")?.let { put("lastState", Str(it)) }
        if (received.containsKey("effectiveUid")) put("lastEffectiveUid", Num(received.getInt("effectiveUid").toDouble()))
    })
}
