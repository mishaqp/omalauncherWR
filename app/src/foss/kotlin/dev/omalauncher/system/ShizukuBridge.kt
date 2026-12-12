package dev.omalauncher.system

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import dev.omalauncher.BuildConfig
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

internal object ShizukuBridge {
    private val commands = Mutex()
    private val generation = AtomicInteger()
    private val pending = AtomicReference<CompletableDeferred<IBinder?>?>()
    private val access = ShizukuAccess()

    init {
        Shizuku.addRequestPermissionResultListener { id, grant ->
            access.complete(id, grant == PackageManager.PERMISSION_GRANTED)
        }
    }

    fun observe(changed: () -> Unit) {
        Shizuku.addBinderReceivedListener { changed() }
        Shizuku.addBinderDeadListener {
            disconnect()
            changed()
        }
    }

    fun state(): AccessState = try {
        when {
            !Shizuku.pingBinder() -> AccessState.MISSING
            Shizuku.isPreV11() || Shizuku.getVersion() < 13 -> AccessState.ERROR
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> AccessState.GRANTED
            Shizuku.shouldShowRequestPermissionRationale() -> AccessState.DENIED
            else -> access.status(SystemClock.elapsedRealtime())
        }
    } catch (_: RuntimeException) {
        AccessState.ERROR
    }

    fun request() {
        when (state()) {
            AccessState.AVAILABLE, AccessState.DENIED -> Unit
            else -> return
        }
        val id = access.start(SystemClock.elapsedRealtime()) ?: return
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) access.complete(id, false)
            else Shizuku.requestPermission(id)
        } catch (_: RuntimeException) {
            access.complete(id, false)
        }
    }

    fun disconnect() {
        generation.incrementAndGet()
        pending.getAndSet(null)?.complete(null)
        access.reset()
    }

    suspend fun execute(context: Context, action: SystemCommand): Boolean {
        val session = generation.get()
        fun allowed() = session == generation.get() && !SystemSafety.disabled(context) && state() == AccessState.GRANTED
        return withContext(Dispatchers.IO) {
            commands.withLock {
                if (!allowed()) return@withLock false
                val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuUserService::class.java))
                    .tag("oml.actions." + Process.myUid())
                    .processNameSuffix("oml_actions")
                    .daemon(false)
                    .version(BuildConfig.VERSION_CODE)
                val result = CompletableDeferred<IBinder?>()
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, service: IBinder) {
                        result.complete(service)
                    }

                    override fun onServiceDisconnected(name: ComponentName) {
                        result.complete(null)
                    }
                }
                pending.set(result)
                try {
                    withContext(Dispatchers.Main.immediate) {
                        if (session != generation.get()) result.complete(null)
                        else Shizuku.bindUserService(args, connection)
                    }
                    val service = withTimeoutOrNull(8_000L) { result.await() } ?: return@withLock false
                    allowed() && send(service, action)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                } finally {
                    pending.compareAndSet(result, null)
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        for (remove in listOf(true, false)) {
                            try {
                                Shizuku.unbindUserService(args, connection, remove)
                            } catch (_: RuntimeException) {
                                continue
                            }
                        }
                    }
                }
            }
        }
    }

    private fun send(service: IBinder, action: SystemCommand): Boolean {
        val request = Parcel.obtain()
        val response = Parcel.obtain()
        try {
            request.writeInterfaceToken(ShizukuUserService.DESCRIPTOR)
            request.writeString(action.encode())
            if (!service.transact(ShizukuUserService.EXECUTE, request, response, 0)) return false
            response.readException()
            return response.readInt() == 1
        } finally {
            request.recycle()
            response.recycle()
        }
    }
}

internal class ShizukuAccess {
    private var next = 0
    private var deadline = 0L
    private var denied = false

    @Synchronized
    fun status(now: Long): AccessState = when {
        now < deadline -> AccessState.REQUESTING
        denied -> AccessState.DENIED
        else -> AccessState.AVAILABLE
    }

    @Synchronized
    fun start(now: Long): Int? {
        if (now < deadline) return null
        deadline = now + 60_000L
        denied = false
        return ++next
    }

    @Synchronized
    fun complete(id: Int, granted: Boolean) {
        if (id == next && deadline != 0L) {
            deadline = 0L
            denied = !granted
        }
    }

    @Synchronized
    fun reset() {
        deadline = 0L
        denied = false
    }
}
