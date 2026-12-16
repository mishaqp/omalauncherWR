package dev.omalauncher.androidwindow

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.UserHandle
import android.util.Log
import dev.omalauncher.BuildConfig
import rikka.shizuku.ShizukuProvider
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

internal const val WINDOW_HELLO = 0x00575255
internal const val WINDOW_GOODBYE = WINDOW_HELLO + 1
internal const val WINDOW_CHANNEL = "dev.omalauncher.androidwindow.owner"
private const val SHIZUKU_DESTROY = 16777115

internal class WindowPermissionProvider : ShizukuProvider() {
    override fun onCreate(): Boolean {
        disableAutomaticSuiInitialization()
        return super.onCreate()
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uid = Binder.getCallingUid()
        if (method != METHOD_SEND_BINDER || (uid != 0 && uid != 2000)) return null
        return super.call(method, arg, extras)
    }
}

internal fun IBinder.control(code: Int, token: IBinder? = null): Boolean {
    val parcel = Parcel.obtain()
    return try {
        parcel.writeInterfaceToken(WINDOW_CHANNEL)
        if (token != null) parcel.writeStrongBinder(token)
        transact(code, parcel, null, IBinder.FLAG_ONEWAY)
    } catch (_: Exception) {
        false
    } finally {
        parcel.recycle()
    }
}

internal class ShizukuWindowService(context: Context) : WindowEndpoint(context) {
    private val appUid = context.applicationInfo.uid
    private val main = Handler(Looper.getMainLooper())
    private val closing = AtomicBoolean()
    private val expired = Runnable { shutdown() }
    private val death = IBinder.DeathRecipient { shutdown() }
    @Volatile private var client: IBinder? = null

    init {
        check(Process.myUid() == 0 || Process.myUid() == 2000)
        check(context.packageName == BuildConfig.APPLICATION_ID && appUid > 0)
        main.postDelayed(expired, 10_000)
    }

    private fun shutdown() {
        if (!closing.compareAndSet(false, true)) return
        main.post {
            try {
                runCatching { client?.unlinkToDeath(death, 0) }
                client = null
                dispose()
            } finally {
                exitProcess(0)
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val caller = Binder.getCallingUid()
        if (code == SHIZUKU_DESTROY) {
            if (caller != 0 && caller != 2000) return false
            shutdown()
            return true
        }
        if (caller != appUid || closing.get()) return false
        if (code == WINDOW_HELLO || code == WINDOW_GOODBYE) {
            data.enforceInterface(WINDOW_CHANNEL)
            val token = data.readStrongBinder() ?: return false
            synchronized(this) {
                if (code == WINDOW_GOODBYE) {
                    if (token === client) shutdown()
                    return true
                }
                if (client != null) return false
                token.linkToDeath(death, 0)
                client = token
                main.removeCallbacks(expired)
                if (!token.control(WINDOW_HELLO, this)) shutdown()
            }
            return true
        }
        if (client == null) return false
        return super.onTransact(code, data, reply, flags)
    }
}

internal object RootWindowProcess {
    @JvmStatic
    fun main(args: Array<String>) {
        if (Process.myUid() != 0 || args.size != 2) exitProcess(1)
        try {
            val uid = args[0].toInt()
            val action = args[1]
            require(action.startsWith(BuildConfig.APPLICATION_ID + ".window."))
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
            val activityThread = Class.forName("android.app.ActivityThread")
            val thread = activityThread.getMethod("systemMain").invoke(null)
            val system = activityThread.getMethod("getSystemContext").invoke(thread) as Context
            val context = Context::class.java.getMethod(
                "createPackageContextAsUser", String::class.java, Int::class.javaPrimitiveType, UserHandle::class.java,
            ).invoke(system, BuildConfig.APPLICATION_ID, 0, UserHandle.getUserHandleForUid(uid)) as Context
            check(context.applicationInfo.uid == uid)
            val endpoint = ShizukuWindowService(context)
            val bundle = Bundle().apply { putBinder(WINDOW_CHANNEL, endpoint) }
            context.sendBroadcast(Intent(action).setPackage(BuildConfig.APPLICATION_ID).putExtra(WINDOW_CHANNEL, bundle))
            Looper.loop()
        } catch (e: Exception) {
            Log.e("WindowProcess", "Root window service failed", e)
        }
        exitProcess(1)
    }
}
