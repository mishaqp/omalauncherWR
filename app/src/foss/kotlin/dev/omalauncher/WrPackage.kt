package dev.omalauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.omalauncher.eta.EtaTasks
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.util.zip.ZipFile

private const val OML_CERT = "4931507fc0ecbdb00ccad796988d319f0ab0944599f7b568953cf93d29863d50"

internal data class WrIdentity(val id: String, val name: String?, val code: Long, val signer: String)

internal fun WrRelease.checkIdentity(installed: WrIdentity, candidate: WrIdentity, debug: Boolean) {
    require(installed.id == WR_PACKAGE && candidate.id == installed.id)
    require(candidate.name == version && candidate.code > installed.code)
    require(installed.signer.isNotBlank() && candidate.signer == installed.signer)
    require(debug || installed.signer == OML_CERT)
    require(LauncherUpdates.compareVersions(requireNotNull(wrNumber(version)), requireNotNull(installed.name?.let(::wrNumber))) > 0)
}

private fun PackageInfo.identity(): WrIdentity {
    val certificate = requireNotNull(signingInfo?.apkContentsSigners?.singleOrNull())
    return WrIdentity(packageName, versionName, longVersionCode, sha256Hex(certificate.toByteArray()))
}

internal fun WrRelease.validate(context: Context, apk: File) {
    val pm = context.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val installed = pm.getPackageInfo(context.packageName, flags)
    val candidate = requireNotNull(pm.getPackageArchiveInfo(apk.absolutePath, flags))
    checkIdentity(installed.identity(), candidate.identity(), BuildConfig.DEBUG)
    ZipFile(apk).use { zip ->
        val libs = zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") && it.endsWith(".so") }.toSet()
        require(libs.all { it.startsWith("lib/arm64-v8a/") })
        require("lib/arm64-v8a/libproot.so" in libs && "lib/arm64-v8a/libeta-chroot.so" in libs)
    }
}

internal fun Activity.requestWrInstall(apk: File): Int? {
    val runtime = (application as App).runtime
    val linux = runtime.bootstrap.state.value
    if (linux is LinuxState.Installing || linux == LinuxState.Removing ||
        runtime.bootstrap.updates.value is JobState.Working || runtime.updates.job is JobState.Working ||
        runtime.widgets.updating || EtaTasks.active.isNotEmpty()
    ) return null
    val allowed = packageManager.canRequestPackageInstalls()
    val intent =
        if (allowed) {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", apk)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null))
        }
    startActivity(intent)
    return if (allowed) null else R.string.wr_update_permission
}
