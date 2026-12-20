package dev.omalauncher.backup

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.Signal
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.BuildConfig
import dev.omalauncher.MainActivity
import dev.omalauncher.eta.EtaBackup
import dev.omalauncher.eta.EtaTasks
import dev.omalauncher.eta.etaDirectory
import dev.omalauncher.linux.LinuxAppList
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.Proot
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.runtime.SecretBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.system.exitProcess

class EtaBusy : IOException("Eta busy")

sealed interface BackupJob {
    data object Idle : BackupJob

    data object Exporting : BackupJob

    data object Exported : BackupJob

    data class ExportFailed(
        val reason: String,
    ) : BackupJob

    data object Reading : BackupJob

    data class Ready(
        val info: BackupInfo,
        val replacedWidgets: List<String>,
        val wrongPassword: Boolean = false,
    ) : BackupJob {
        val hasEta get() = BackupPart.Eta in info.parts
        val asksPassword get() = hasEta || BackupPart.Keys in info.parts
    }

    data class ImportFailed(
        val error: Exception,
    ) : BackupJob

    data object Restarting : BackupJob
}

@MainThread
class Backup(
    private val context: Context,
    private val proot: Proot,
    private val pacman: Pacman,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = AndroidPrefs(context)
    private val swap by lazy { BackupSwap(context.filesDir, prefs, etaDirectory(context)) }
    private val eta by lazy { EtaBackup(etaDirectory(context), context.filesDir) }

    var job by mutableStateOf<BackupJob>(BackupJob.Idle)
        private set

    private val busy get() = job == BackupJob.Exporting || job == BackupJob.Reading || job == BackupJob.Restarting

    suspend fun sizes(): Map<BackupPart, Long> =
        withContext(Dispatchers.IO) {
            BackupPart.entries.associateWith { part ->
                when (part) {
                    BackupPart.Eta -> eta.size()
                    BackupPart.EtaWorkshop -> eta.workshopSize()
                    BackupPart.Keys -> widgetKeys().values.sumOf { it.size.toLong() }
                    BackupPart.LinuxApps -> linuxApps().let { if (it.isEmpty()) 0 else LinuxAppList.encode(it).length.toLong() }
                    else -> BackupFile.size(context.filesDir, part)
                }
            }
        }

    @WorkerThread
    private fun linuxApps(): List<String> = (pacman.addedByUser() + LinuxAppList(context.filesDir).read()).distinct().sorted()

    @WorkerThread
    private fun widgetKeys(): WidgetKeys =
        File(context.filesDir, "widgets")
            .list()
            .orEmpty()
            .filter { it.endsWith(".owl") }
            .mapNotNull { name -> sealed(context.filesDir, name).takeIf { it.isFile }?.let { SecretBox.unseal(it.readBytes()) }?.let { name to it } }
            .filter { BackupKeys.isFilled(it.second) }
            .toMap()

    fun export(
        to: Uri,
        parts: Set<BackupPart>,
        password: String? = null,
    ) {
        if (busy || parts.isEmpty()) return
        job = BackupJob.Exporting
        LauncherDiagnostics.event(Area.Backup, Signal.Export)
        scope.launch {
            job =
                try {
                    withContext(Dispatchers.IO) { write(to, parts, password) }
                    LauncherDiagnostics.event(Area.Backup, Signal.Done)
                    BackupJob.Exported
                } catch (e: Exception) {
                    LauncherDiagnostics.failure(Area.Backup, e)
                    Log.e(TAG, "export failed", e)
                    BackupJob.ExportFailed(e.message ?: e.toString())
                }
        }
    }

    @WorkerThread
    private fun write(
        to: Uri,
        parts: Set<BackupPart>,
        password: String?,
    ) {
        val info = BackupInfo(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, System.currentTimeMillis(), parts)
        val temporary = if (BackupPart.Eta in parts) File.createTempFile("eta-", ".bin", context.cacheDir) else null
        try {
            if (temporary != null) eta.export(temporary, checkNotNull(password), BackupPart.EtaKeys in parts, BackupPart.EtaWorkshop in parts)
            val keys = if (BackupPart.Keys in parts) BackupKeys.lock(widgetKeys(), checkNotNull(password)) else null
            val out = context.contentResolver.openOutputStream(to, "wt") ?: throw FileNotFoundException("$to")
            val apps = if (BackupPart.LinuxApps in parts) linuxApps() else null
            out.use { BackupFile.write(it, context.filesDir, prefs.saved(parts), info, keys, apps, temporary) }
        } catch (e: Exception) {
            delete(to)
            throw e
        } finally {
            temporary?.delete()
        }
    }

    fun cancelExport(to: Uri) {
        scope.launch(Dispatchers.IO) { delete(to) }
    }

    @WorkerThread
    private fun delete(document: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, document) }
    }

    fun read(from: Uri) {
        if (busy) return
        job = BackupJob.Reading
        scope.launch {
            job =
                try {
                    withContext(Dispatchers.IO) {
                        swap.clearStaging()
                        if (!swap.staging.mkdirs()) throw IOException("can't create ${swap.staging}")
                        val input = context.contentResolver.openInputStream(from) ?: throw FileNotFoundException("$from")
                        val info = input.use { BackupFile.unpack(it, swap.staging, BuildConfig.VERSION_CODE) }
                        BackupJob.Ready(info, if (BackupPart.Home in info.parts) WidgetMerge(context.filesDir, swap.staging).replaced() else emptyList())
                    }
                } catch (e: Exception) {
                    LauncherDiagnostics.failure(Area.Backup, e)
                    Log.e(TAG, "can't read the export", e)
                    withContext(Dispatchers.IO) { runCatching { swap.clearStaging() } }
                    BackupJob.ImportFailed(e)
                }
        }
    }

    fun cancelImport() {
        if (job !is BackupJob.Ready) return
        job = BackupJob.Reading
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { swap.clearStaging() } }
            job = BackupJob.Idle
        }
    }

    fun import(password: String = "") {
        val ready = job as? BackupJob.Ready ?: return
        job = BackupJob.Restarting
        LauncherDiagnostics.event(Area.Backup, Signal.Import)
        scope.launch {
            try {
                if (EtaTasks.active.isNotEmpty()) throw EtaBusy()
                withContext(Dispatchers.IO) { prepare(ready, password) }
                if (EtaTasks.active.isNotEmpty()) throw EtaBusy()
                withContext(Dispatchers.IO) {
                    swap.commit()
                    proot.killAll()
                    LauncherDiagnostics.event(Area.Backup, Signal.Done)
                    LauncherDiagnostics.beforeRestart()
                }
            } catch (_: WrongPassword) {
                LauncherDiagnostics.event(Area.Backup, Signal.Denied)
                job = ready.copy(wrongPassword = true)
                return@launch
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { swap.clearStaging() } }
                LauncherDiagnostics.failure(Area.Backup, e)
                Log.e(TAG, "can't start the import", e)
                job = BackupJob.ImportFailed(e)
                return@launch
            }
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            exitProcess(0)
        }
    }

    @WorkerThread
    private fun prepare(ready: BackupJob.Ready, password: String) {
        if (ready.hasEta && password.isEmpty()) throw WrongPassword()
        if (BackupPart.Keys in ready.info.parts && password.isNotEmpty()) unlockKeys(password)
        if (ready.hasEta) {
            swap.prepareEta { destination ->
                eta.prepare(File(swap.staging, BackupFile.ETA), password, BackupPart.EtaKeys in ready.info.parts,
                    destination, BackupPart.EtaWorkshop in ready.info.parts)
            }
        }
    }

    @WorkerThread
    private fun unlockKeys(password: String) {
        val keys = BackupKeys.unlock(File(swap.staging, BackupFile.KEYS).readText(), password)
        val files = File(swap.staging, BackupFile.FILES)
        for ((widget, key) in keys) {
            if (!BackupContents.savesFile("widgets/$widget") || !File(files, "widgets/$widget").isFile) continue
            writeAtomically(sealed(files, widget), SecretBox.seal(key) ?: throw IOException("can't encrypt the keys"))
        }
    }

    companion object {
        private const val TAG = "backup"

        var outcomeAtStart: SwapOutcome? = null
            private set

        private var toShow = false

        fun applyPending(context: Context) {
            val prefs = AndroidPrefs(context)
            if (!BackupSwap(context.filesDir, prefs).pending()) return
            val swap = BackupSwap(context.filesDir, prefs, etaDirectory(context))
            outcomeAtStart = swap.apply().also { Log.i(TAG, "import: $it") }
            toShow = true
        }

        fun takeOutcomeToShow() = toShow.also { toShow = false }
    }
}

private fun sealed(
    base: File,
    widget: String,
) = File(base, "widget-state/$widget.secret")

private class AndroidPrefs(
    private val context: Context,
) : PrefsAccess {
    private fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun read(name: String): Map<String, Any> = prefs(name).all.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

    override fun change(
        name: String,
        remove: Set<String>,
        put: Map<String, Any>,
    ) {
        if (remove.isEmpty() && put.isEmpty()) return
        val editor = prefs(name).edit()
        remove.forEach(editor::remove)
        for ((key, value) in put) {
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> error("$name/$key is a ${value.javaClass.name}")
            }
        }
        if (!editor.commit()) throw IOException("can't save $name")
    }
}
