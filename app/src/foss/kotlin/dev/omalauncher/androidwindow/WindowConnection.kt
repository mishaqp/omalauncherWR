package dev.omalauncher.androidwindow

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import androidx.core.content.ContextCompat
import dev.omalauncher.BuildConfig
import rikka.shizuku.Shizuku
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class WindowConnection(context: Context) {
    val supported = true
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var current: Attempt? = null

    fun connect(
        method: AndroidMethod,
        onReady: (AndroidMethod, IBinder) -> Unit,
        onFailure: (String) -> Unit,
        recovery: Boolean = false,
    ) {
        disconnect()
        val preferred = when {
            method != AndroidMethod.Auto -> method
            Build.VERSION.SDK_INT <= 33 && hasShellService() -> AndroidMethod.Shizuku
            else -> AndroidMethod.Root
        }
        val attempt = Attempt(preferred, method == AndroidMethod.Auto, onReady, onFailure, recovery)
        current = attempt
        attempt.start()
    }

    private fun hasShellService() = runCatching {
        Shizuku.pingBinder() && Shizuku.getVersion() >= 13 && Shizuku.getUid() == 2000
    }.getOrDefault(false)

    fun disconnect() {
        val attempt = current ?: return
        current = null
        attempt.stop()
    }

    private inner class Attempt(
        private val method: AndroidMethod,
        private val automatic: Boolean,
        private val onReady: (AndroidMethod, IBinder) -> Unit,
        private val onFailure: (String) -> Unit,
        private val recovery: Boolean,
    ) : ServiceConnection, IBinder.DeathRecipient {
        private val active get() = current === this
        private val tag = UUID.randomUUID().toString()
        private val root = method == AndroidMethod.Root
        private var connected = false
        private var endpoint: IBinder? = null
        private var receiver: BroadcastReceiver? = null
        private var child: java.lang.Process? = null
        private var args: Shizuku.UserServiceArgs? = null
        private val request = tag.hashCode() and 0x7fff
        private val timeout = Runnable { fail(if (root) "ROOT_TIMEOUT" else "SHIZUKU_TIMEOUT") }
        private val dead = Shizuku.OnBinderDeadListener { binderDied() }
        private val permission = Shizuku.OnRequestPermissionResultListener { code, result ->
            main.post {
                if (active && code == request && args == null) {
                    if (result == PackageManager.PERMISSION_GRANTED) bindShizuku() else fail("SHIZUKU_DENIED")
                }
            }
        }
        private val token = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != WINDOW_HELLO) return false
                val uid = getCallingUid()
                if (uid != 0 && (root || uid != 2000)) return false
                data.enforceInterface(WINDOW_CHANNEL)
                val remote = data.readStrongBinder() ?: return false
                main.post {
                    if (active && !connected && endpoint === remote) {
                        main.removeCallbacks(timeout)
                        connected = true
                        onReady(method, remote)
                    }
                }
                return true
            }
        }

        fun start() {
            main.postDelayed(timeout, if (root) 20_000 else 40_000)
            try {
                if (root) {
                    startRoot()
                } else if (!Shizuku.pingBinder() || Shizuku.getVersion() < 13) {
                    fail("SHIZUKU_UNAVAILABLE")
                } else {
                    Shizuku.addBinderDeadListener(dead)
                    if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                        bindShizuku()
                    } else if (recovery) {
                        fail("SHIZUKU_DENIED")
                    } else {
                        Shizuku.addRequestPermissionResultListener(permission)
                        Shizuku.requestPermission(request)
                    }
                }
            } catch (_: Exception) {
                fail(if (root) "ROOT_UNAVAILABLE" else "SHIZUKU_UNAVAILABLE")
            }
        }

        private fun bindShizuku() {
            val service = ComponentName(app, ShizukuWindowService::class.java)
            val options = Shizuku.UserServiceArgs(service)
                .daemon(false)
                .tag(tag)
                .version(BuildConfig.VERSION_CODE)
                .processNameSuffix("oml_window")
            args = options
            main.removeCallbacks(timeout)
            main.postDelayed(timeout, 12_000)
            try {
                Shizuku.bindUserService(options, this)
            } catch (_: Exception) {
                fail("SHIZUKU_UNAVAILABLE")
            }
        }

        private fun startRoot() {
            val action = "${BuildConfig.APPLICATION_ID}.window.$tag"
            val listener = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!active || intent.action != action) return
                    val remote = intent.getBundleExtra(WINDOW_CHANNEL)?.getBinder(WINDOW_CHANNEL) ?: return
                    unregister()
                    attach(remote)
                }
            }
            ContextCompat.registerReceiver(app, listener, IntentFilter(action),
                "android.permission.BROADCAST_PACKAGE_REMOVED", main, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = listener
            val apk = app.applicationInfo.sourceDir
            check(apk.startsWith("/") && '\'' !in apk && '\n' !in apk && '\r' !in apk)
            val entry = RootWindowProcess::class.java.name
            val command = "CLASSPATH='$apk' exec /system/bin/app_process /system/bin " +
                "--nice-name=${BuildConfig.APPLICATION_ID}:oml_window $entry ${Process.myUid()} $action"
            thread(name = "window-auth", isDaemon = true) {
                try {
                    val process = ProcessBuilder("su", "-c", command)
                        .redirectOutput(File("/dev/null")).redirectError(File("/dev/null")).start()
                    process.outputStream.close()
                    main.post { if (active) child = process else process.destroy() }
                    if (process.waitFor(20, TimeUnit.SECONDS)) {
                        main.post { if (active && endpoint == null) fail("ROOT_UNAVAILABLE") }
                    }
                } catch (_: Exception) {
                    main.post { if (active && endpoint == null) fail("ROOT_UNAVAILABLE") }
                }
            }
        }

        private fun unregister() {
            receiver?.let { app.unregisterReceiver(it) }
            receiver = null
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            main.post { attach(service) }
        }

        private fun attach(remote: IBinder) {
            if (!active || endpoint != null) return
            endpoint = remote
            try {
                remote.linkToDeath(this, 0)
                if (!remote.control(WINDOW_HELLO, token)) fail("SERVICE_UNTRUSTED")
            } catch (_: Exception) {
                fail("SERVICE_UNTRUSTED")
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = binderDied()

        override fun binderDied() {
            main.post { fail("SERVICE_DIED") }
        }

        private fun fail(code: String) {
            if (!active) return
            disconnect()
            if (automatic && !connected && code != "SHIZUKU_DENIED" && (!root || Shizuku.pingBinder())) {
                connect(if (root) AndroidMethod.Shizuku else AndroidMethod.Root, onReady, onFailure)
            } else {
                onFailure(code)
            }
        }

        fun stop() {
            main.removeCallbacks(timeout)
            unregister()
            endpoint?.let {
                runCatching { it.unlinkToDeath(this, 0) }
                it.control(WINDOW_GOODBYE, token)
            }
            endpoint = null
            child?.let { process ->
                if (!connected) process.destroy()
                else main.postDelayed({ if (process.isAlive) process.destroy() }, 3_000)
            }
            child = null
            if (!root) {
                Shizuku.removeRequestPermissionResultListener(permission)
                Shizuku.removeBinderDeadListener(dead)
                args?.let { runCatching { Shizuku.unbindUserService(it, this, false) } }
                args = null
            }
        }
    }
}
