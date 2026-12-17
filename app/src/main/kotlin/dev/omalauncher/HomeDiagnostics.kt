package dev.omalauncher

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import dev.omalauncher.RecoveryEvent.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object HomeDiagnostics {
    private val journal = RecoveryLog()
    private val main = Handler(Looper.getMainLooper())
    private val worker = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "home-recovery").apply { isDaemon = true }
    }.apply {
        setKeepAliveTime(8, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
        removeOnCancelPolicy = true
    }
    private val pending = AtomicBoolean()
    private val watching = AtomicBoolean()
    private val initialized = AtomicBoolean()
    private var store: AtomicFile? = null
    @Volatile private var previous = emptyList<RecoverySample>()
    @Volatile var mode = HomeMode.UNKNOWN
    @Volatile var flags = 0

    fun start(app: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val application = app.applicationContext
        worker.execute {
            previous = runCatching {
                val file = AtomicFile(File(application.noBackupFilesDir, "home-recovery.txt"))
                store = file
                file.openRead().bufferedReader().useLines { lines ->
                    lines.take(RecoveryLog.LIMIT).mapNotNull(RecoverySample::read).toList()
                }
            }.getOrDefault(emptyList())
        }
        record(PROCESS, SystemClock.uptimeMillis() - Process.getStartUptimeMillis())
    }

    fun record(event: RecoveryEvent, ms: Long = 0, trace: QuickstepTrace? = null) {
        val at = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        journal.add(RecoverySample(at, event, mode, ms.coerceAtLeast(0), flags, trace))
        if (initialized.get() && pending.compareAndSet(false, true)) worker.schedule({
            pending.set(false)
            val file = store ?: return@schedule
            val out = runCatching { file.startWrite() }.getOrNull() ?: return@schedule
            try {
                out.write(journal.snapshot().joinToString("\n") { it.row() }.toByteArray())
                file.finishWrite(out)
            } catch (_: Exception) {
                file.failWrite(out)
            }
        }, 1200, TimeUnit.MILLISECONDS)
    }

    fun probe() {
        if (!watching.compareAndSet(false, true)) return
        val start = SystemClock.uptimeMillis()
        val alarm = worker.schedule({
            val age = SystemClock.uptimeMillis() - start
            if (watching.get() && age >= 400) {
                val kind = RecoveryLog.classify(main.looper.thread.stackTrace)
                if (watching.get()) record(kind, age)
            }
        }, 400, TimeUnit.MILLISECONDS)
        main.post {
            alarm.cancel(false)
            watching.set(false)
            val delay = SystemClock.uptimeMillis() - start
            if (delay >= 80) record(MAIN_QUEUE, delay)
        }
    }

    suspend fun export(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val exits = if (Build.VERSION.SDK_INT >= 30) runCatching {
                context.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(null, 0, 5)
                    .filter { it.processName == context.packageName }.map { it.reason }
            }.getOrNull() else null
            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { out ->
                out.appendLine("OML recovery 1  build=${BuildConfig.VERSION_CODE}  sdk=${Build.VERSION.SDK_INT}")
                out.appendLine("previous exits (ApplicationExitInfo reason codes) ${exits?.joinToString() ?: "-"}")
                out.appendLine("flags 1 focus, 2 IME, 4 menu, 8 moving, 16 input, 32 terminal lock, 64 live Android session (including hidden), 128 ready")
                if (previous.isNotEmpty()) out.appendLine("Earlier builds may omit flag 64 on pages without the Android tile.")
                out.appendLine("Quickstep fields: q=request number (0 for launch), from=source, to=visible target, match=selection, result=outcome")
                out.appendLine("process_ms event page duration_ms flags")
                if (previous.isNotEmpty()) {
                    out.appendLine("[previous process]")
                    previous.forEach { out.appendLine(it.row()) }
                }
                out.appendLine("[current process]")
                journal.snapshot().forEach { out.appendLine(it.row()) }
            }
            true
        }.getOrDefault(false)
    }
}
