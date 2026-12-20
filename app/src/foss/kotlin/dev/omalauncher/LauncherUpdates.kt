package dev.omalauncher

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.Signal
import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.net.httpGet
import dev.omalauncher.system.installerOf
import dev.omalauncher.system.openUrl
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** An install an F-Droid client made never asks GitHub: F-Droid ships each release some days later and updates it itself. */
class LauncherUpdates(
    private val context: Context,
) {
    private val wr = BuildConfig.APPLICATION_ID == WR_PACKAGE
    private val scope = MainScope()
    private var checkedAt = 0L
    private val prefs by lazy { context.getSharedPreferences("wr-updates", Context.MODE_PRIVATE) }
    private val autoState by lazy { mutableStateOf(prefs.getBoolean("auto", !BuildConfig.DEBUG)) }
    private val previewState by lazy { mutableStateOf(prefs.getBoolean("preview", true)) }
    private var transport: WrTransport = GitHubTransport
    private var inForeground = false
    private var wake: Job? = null
    private var task: Job? = null
    private var generation = 0L
    private var automaticCheck = false
    private val files = Mutex()
    private val dir get() = File(context.cacheDir, "wr-update")
    private var ready by mutableStateOf<File?>(null)
    private var page: String? = null

    internal val controls: (@Composable (Boolean) -> Unit)?
        get() = if (wr) ({ busy -> WrUpdatePanel(this, busy) }) else null

    val automatic get() = autoState.value
    val preview get() = previewState.value
    val verified get() = ready != null
    var problem by mutableStateOf<Int?>(null)
        private set
    var progress by mutableStateOf<Int?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var checked by mutableStateOf(false)
        private set
    var version by mutableStateOf<String?>(null)
        private set
    internal var release by mutableStateOf<WrRelease?>(null)
        private set
    val available get() = !wr && version != null
    val failed = false

    fun foreground() {
        inForeground = true
        if (!wr || wake?.isActive == true) return
        wake = scope.launch {
            delay(15_000)
            check()
        }
    }

    fun background() {
        inForeground = false
        wake?.cancel()
    }

    fun setAutomatic(value: Boolean) {
        autoState.value = value
        prefs.edit { putBoolean("auto", value) }
        if (!value) {
            wake?.cancel()
            if (automaticCheck) cancel()
        } else {
            check()
        }
    }

    fun setPreview(value: Boolean) {
        if (preview == value) return
        cancel()
        previewState.value = value
        prefs.edit { putBoolean("preview", value).remove("checked") }
        release = null
        version = null
        checked = false
        clearFile()
        check(force = true)
    }

    private fun clearFile() {
        val old = ready ?: return
        ready = null
        scope.launch(Dispatchers.IO) { old.delete() }
    }

    fun cancel() {
        generation++
        task?.cancel()
        task = null
        checking = false
        automaticCheck = false
        progress = null
        problem = null
    }

    fun check(force: Boolean = false) {
        if (checking || progress != null) return
        if (!force) {
            if (wr && !automatic) return
            val last = if (wr) prefs.getLong("checked", 0) else checkedAt
            if (System.currentTimeMillis() - maxOf(last, checkedAt) in 0 until CHECK_EVERY || (wr && verified)) return
        }
        val stamp = ++generation
        checking = true
        LauncherDiagnostics.event(Area.Update, Signal.Request)
        automaticCheck = !force
        problem = null
        val previews = wr && preview
        task = scope.launch {
            try {
                if (wr) {
                    val next = withContext(Dispatchers.IO) {
                        transport.findRelease(BuildConfig.VERSION_NAME, previews)
                    }
                    if (release != next) clearFile()
                    release = next
                    version = next?.version
                    checked = true
                    if (next == null) {
                        prefs.edit { putLong("checked", System.currentTimeMillis()) }
                    } else {
                        prefs.edit { remove("checked") }
                        if (!force && inForeground && prefs.getString("noticed", null) != next.version) {
                            android.widget.Toast.makeText(
                                context, context.getString(R.string.wr_update_title) + " · " + next.version,
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                            prefs.edit { putString("noticed", next.version) }
                        }
                    }
                } else {
                    val newer = withContext(Dispatchers.IO) {
                        val source = releaseFeed(BuildConfig.APPLICATION_ID, installerOf(context)) ?: return@withContext null
                        newerRelease(String(httpGet(source)), BuildConfig.VERSION_NAME)
                    }
                    page = newer?.second
                    version = newer?.first
                }
                checkedAt = System.currentTimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LauncherDiagnostics.failure(Area.Update, e)
                if (stamp == generation) {
                    problem = R.string.wr_update_network
                    checkedAt = System.currentTimeMillis()
                    Log.w(TAG, "Update check failed", e)
                }
            } finally {
                if (stamp == generation) {
                    checking = false
                    automaticCheck = false
                }
            }
        }
    }

    fun download() = transfer(null)

    fun install(activity: Activity) = transfer(activity)

    private fun transfer(activity: Activity?) {
        val install = activity != null
        val item = release ?: return
        if (checking || progress != null || install != verified) return
        val existing = ready
        val stamp = ++generation
        progress = if (install) 100 else 0
        LauncherDiagnostics.event(Area.Update, if (install) Signal.Launch else Signal.Load)
        problem = null
        task = scope.launch {
            var pending: File? = null
            try {
                val apk = withContext(Dispatchers.IO) {
                    files.withLock {
                        val path = existing ?: run {
                            val folder = dir
                            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Update cache unavailable")
                            folder.listFiles()?.filter { it.name.startsWith("wr-") }?.forEach { it.delete() }
                            File.createTempFile("wr-", ".apk", folder).also { pending = it }
                        }
                        val active = coroutineContext
                        if (install) {
                            path.inputStream().use { item.verifyStream(it, null) { active.ensureActive() } }
                        } else {
                            transport.open(item.url).use { input ->
                                path.outputStream().use { out ->
                                    item.verifyStream(input, out) { percent ->
                                        active.ensureActive()
                                        scope.launch { if (stamp == generation && progress != null) progress = percent }
                                    }
                                }
                            }
                        }
                        item.validate(context, path)
                        path
                    }
                }
                if (install) {
                    if (!activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus()) {
                        problem = try {
                            activity.requestWrInstall(apk)
                        } catch (_: Exception) {
                            R.string.wr_update_installer
                        }
                    }
                } else {
                    ready = apk
                    pending = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LauncherDiagnostics.failure(Area.Update, e)
                if (stamp == generation) {
                    if (install) clearFile()
                    problem = if (e is IOException && !install) R.string.wr_update_transfer else R.string.wr_update_unsafe
                    Log.w(TAG, "Cannot verify update", e)
                }
            } finally {
                pending?.let { file -> scope.launch(Dispatchers.IO) { file.delete() } }
                if (stamp == generation) progress = null
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun start(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        val page = page ?: return
        if (!context.openUrl(page)) Log.w(TAG, "no app opens $page")
    }

    @Suppress("UNUSED_PARAMETER")
    fun onResult(resultCode: Int) {}

    internal companion object {
        const val TAG = "LauncherUpdates"
        const val RELEASES = "https://api.github.com/repos/SimonSchubert/omalauncher/releases?per_page=20"
        const val CHECK_EVERY = 60 * 60_000L

        val FDROID_CLIENTS = setOf("org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.machiav3lli.fdroid")

        fun releaseFeed(applicationId: String, installer: String?): String? =
            RELEASES.takeIf { applicationId == "dev.omalauncher" && installer !in FDROID_CLIENTS }

        private val TAG_VERSION = Regex("""v(\d+(?:\.\d+)*)""")

        /** GitHub releases also hold drafts, pre-releases and tags that aren't the app's, like mesa-zink-…; the app's are like v1.5.0. */
        fun newerRelease(
            json: String,
            current: String,
        ): Pair<String, String>? {
            val releases = JSONArray(json)
            val versions =
                (0 until releases.length()).mapNotNull { i ->
                    val r = releases.getJSONObject(i)
                    if (r.optBoolean("draft") || r.optBoolean("prerelease")) return@mapNotNull null
                    val version = TAG_VERSION.matchEntire(r.optString("tag_name"))?.groupValues?.get(1) ?: return@mapNotNull null
                    version to r.optString("html_url")
                }
            return versions.filter { compareVersions(it.first, current) > 0 }.maxWithOrNull { a, b -> compareVersions(a.first, b.first) }
        }

        fun compareVersions(
            a: String,
            b: String,
        ): Int {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            return 0
        }
    }
}
