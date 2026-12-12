package dev.omalauncher.system

import android.app.Application
import android.content.Context
import dev.omalauncher.system.xposed.ClockStyle
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

internal object XposedBridge {
    val revision = MutableStateFlow(0)
    private val writes = Mutex()
    private val connection = AtomicReference<XposedService?>()

    @Volatile private var app: Application? = null

    private val listener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            connection.set(service)
            revision.update { it + 1 }
            SystemActions.syncClock()
        }

        override fun onServiceDied(service: XposedService) {
            if (connection.compareAndSet(service, null)) revision.update { it + 1 }
        }
    }

    @Synchronized
    fun install(context: Context) {
        if (app != null) return
        app = context.applicationContext as? Application ?: return
        XposedServiceHelper.registerListener(listener)
    }

    suspend fun status(): XposedStatus = withContext(Dispatchers.IO) {
        val service = connection.get() ?: return@withContext XposedStatus.DISCONNECTED
        val state = try {
            val apiVersion = service.apiVersion
            if (apiVersion < XposedService.API_101 || !service.hasPreferences()) {
                XposedStatus.UNSUPPORTED
            } else if (ClockStyle.SYSTEM_UI !in service.scope) {
                XposedStatus.NO_SCOPE
            } else if (apiVersion >= XposedService.API_102) {
                val target = try {
                    service.runningTargets.firstOrNull { it.processName == ClockStyle.SYSTEM_UI }?.state
                } catch (_: UnsupportedOperationException) {
                    null
                }
                when (target) {
                    null -> XposedStatus.SCOPED
                    HookedTarget.State.UP_TO_DATE -> XposedStatus.LOADED
                    HookedTarget.State.STALE, HookedTarget.State.RELOADING -> XposedStatus.STALE
                    HookedTarget.State.FAILED -> XposedStatus.FAILED
                }
            } else {
                XposedStatus.SCOPED
            }
        } catch (_: UnsupportedOperationException) {
            XposedStatus.UNSUPPORTED
        } catch (_: RuntimeException) {
            XposedStatus.FAILED
        }
        if (connection.get() === service) state else XposedStatus.DISCONNECTED
    }

    suspend fun requestClockScope(): Boolean = withContext(Dispatchers.IO) {
        val service = connection.get() ?: return@withContext false
        val context = app ?: return@withContext false
        if (SystemSafety.disabled(context) || status() != XposedStatus.NO_SCOPE) return@withContext false
        val reply = CompletableDeferred<Boolean>()
        try {
            service.requestScope(listOf(ClockStyle.SYSTEM_UI), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    reply.complete(ClockStyle.SYSTEM_UI in approved)
                }

                override fun onScopeRequestFailed(message: String) {
                    reply.complete(false)
                }
            })
        } catch (_: RuntimeException) {
            return@withContext false
        }
        val granted = withTimeoutOrNull(60_000L) { reply.await() } == true
        granted && connection.get() === service && !SystemSafety.disabled(context)
    }

    suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        writes.withLock {
            val context = app ?: return@withLock false
            val service = connection.get() ?: return@withLock false
            try {
                if (service.apiVersion < XposedService.API_101 || !service.hasPreferences()) return@withLock false
                val options = service.getRemotePreferences(ClockStyle.GROUP)
                val enabled = !SystemSafety.disabled(context)
                val saved = options.edit()
                    .putBoolean(ClockStyle.BOLD, enabled && SystemOptions.bold(context))
                    .putBoolean(ClockStyle.DATE, enabled && SystemOptions.date(context))
                    .commit()
                saved && connection.get() === service
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    private fun XposedService.hasPreferences() = (frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L
}
