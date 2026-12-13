package dev.omalauncher.system

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.R
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class Feature(val key: String, val label: Int) {
    SAFE(SystemSafety.SAFE, R.string.integration_safe),
    WINDOWS("windows", R.string.integration_windows),
    STOP("stop", R.string.integration_stop),
    DIRECT("direct", R.string.integration_direct),
    BOLD("bold", R.string.integration_bold),
    DATE("date", R.string.integration_date),
}

internal object SystemOptions {
    fun read(context: Context, feature: Feature) = SystemSafety.prefs(context).getBoolean(feature.key, false)
    fun bold(context: Context) = read(context, Feature.BOLD)
    fun date(context: Context) = read(context, Feature.DATE)
}

internal enum class Provider(val label: Int) {
    ROOT(R.string.integration_root),
    SHIZUKU(R.string.integration_shizuku),
}

internal enum class Radio(val label: Int, val panel: String, private val key: String) {
    WIFI(R.string.integration_wifi, "wifi", Settings.Global.WIFI_ON),
    BLUETOOTH(R.string.integration_bluetooth, "bluetooth", Settings.Global.BLUETOOTH_ON);

    fun state(context: Context): Boolean? =
        runCatching { radioState(this == WIFI, Settings.Global.getInt(context.contentResolver, key, -1)) }.getOrNull()
}

internal fun radioState(wifi: Boolean, value: Int): Boolean? = when (value) {
    0 -> false
    1 -> true
    2 -> if (wifi) true else null
    3 -> if (wifi) false else null
    else -> null
}

internal data class SystemEvent(val label: Int, val result: Int, val time: Long = System.currentTimeMillis())

internal class AccessSession {
    @Volatile var generation = 0
        private set
    var selected by mutableStateOf<Provider?>(null)
        private set
    var pending by mutableStateOf<Provider?>(null)
        private set
    val rootTicket get() = if (selected == Provider.ROOT) generation else null

    fun start(provider: Provider, disabled: Boolean): Int? {
        if (disabled || pending != null || selected != null) return null
        pending = provider
        return ++generation
    }

    fun finish(ticket: Int, result: AccessState): Boolean {
        if (ticket != generation) return false
        val provider = pending ?: return false
        pending = null
        if (result == AccessState.GRANTED) selected = provider
        return true
    }

    fun disconnect(): Provider? {
        generation++
        val provider = selected ?: pending
        pending = null
        selected = null
        return provider
    }
}

internal object SystemActions {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commands = Mutex()
    private val session = AccessSession()
    private val generation get() = session.generation
    val rootTicket get() = session.rootTicket
    val selected get() = session.selected
    val pending get() = session.pending
    var root by mutableStateOf(AccessState.MISSING)
        private set
    var shizuku by mutableStateOf(AccessState.MISSING)
        private set
    var requestingScope by mutableStateOf(false)
        private set
    var clockFailed by mutableStateOf(false)
        private set
    val events = MutableStateFlow(emptyList<SystemEvent>())

    private fun record(label: Int, result: Int) {
        events.update { (listOf(SystemEvent(label, result)) + it).take(20) }
    }

    private fun result(label: Int, ok: Boolean) =
        record(label, if (ok) R.string.integration_done else R.string.integration_failed)

    fun install(context: Context) {
        ShizukuBridge.observe {
            worker.launch { detect(context) }
        }
        detect(context)
    }

    fun detect(context: Context) {
        if (SystemSafety.disabled(context)) return
        val ticket = generation
        worker.launch {
            val (su, access) = withContext(Dispatchers.IO) {
                val found = runCatching {
                    System.getenv("PATH").orEmpty().split(':').any { it.startsWith("/") && File(it, "su").canExecute() }
                }.getOrDefault(false)
                found to ShizukuBridge.state()
            }
            if (ticket != generation || pending != null) return@launch
            if (root == AccessState.MISSING && su) root = AccessState.AVAILABLE
            shizuku = access
            if (selected == Provider.SHIZUKU && access != AccessState.GRANTED) disconnect()
        }
    }

    fun disconnect() {
        val provider = session.disconnect()
        if (root == AccessState.GRANTED || root == AccessState.REQUESTING) root = AccessState.AVAILABLE
        if (shizuku == AccessState.REQUESTING) shizuku = AccessState.AVAILABLE
        ShizukuBridge.disconnect()
        if (provider != null) record(provider.label, R.string.integration_disconnect)
    }

    fun request(context: Context, provider: Provider) {
        val ticket = session.start(provider, SystemSafety.disabled(context)) ?: return
        worker.launch {
            val access = if (provider == Provider.ROOT) {
                root = AccessState.REQUESTING
                withContext(Dispatchers.IO) { CommandRunner.probe() }
            } else {
                shizuku = AccessState.REQUESTING
                ShizukuBridge.request()
                var state = withContext(Dispatchers.IO) { ShizukuBridge.state() }
                while (state == AccessState.REQUESTING && ticket == generation) {
                    delay(400)
                    state = withContext(Dispatchers.IO) { ShizukuBridge.state() }
                }
                state
            }
            if (SystemSafety.disabled(context) || !session.finish(ticket, access)) return@launch
            if (provider == Provider.ROOT) root = access else shizuku = access
            record(provider.label, access.label())
        }
    }

    fun set(context: Context, feature: Feature, value: Boolean) {
        if (feature != Feature.SAFE && SystemSafety.disabled(context)) return
        val hasClock = SystemOptions.bold(context) || SystemOptions.date(context)
        if (feature == Feature.SAFE) {
            SystemSafety.setDisabled(context, value)
            if (value) disconnect()
        } else {
            SystemSafety.prefs(context).edit { putBoolean(feature.key, value) }
        }
        record(feature.label, if (value) R.string.style_on else R.string.style_off)
        if (feature == Feature.BOLD || feature == Feature.DATE || (feature == Feature.SAFE && (hasClock || clockFailed))) {
            syncClock()
        }
    }

    fun requestClockScope() {
        if (requestingScope) return
        requestingScope = true
        worker.launch {
            try {
                val granted = XposedBridge.requestClockScope()
                record(R.string.integration_xposed, if (granted) R.string.integration_granted else R.string.integration_no_scope)
                if (granted) syncClock()
            } finally {
                requestingScope = false
            }
        }
    }

    fun clockUnavailable() {
        clockFailed = true
        record(R.string.integration_clock, R.string.integration_sync_failed)
    }

    fun syncClock() {
        worker.launch {
            if (XposedBridge.sync()) clockFailed = false else clockUnavailable()
        }
    }

    fun windowsEnabled(context: Context) = !SystemSafety.disabled(context) && SystemOptions.read(context, Feature.WINDOWS)

    fun enabled(context: Context, feature: Feature) =
        selected != null && !SystemSafety.disabled(context) && SystemOptions.read(context, feature)

    fun stopEnabled(context: Context) = enabled(context, Feature.STOP)

    private suspend fun execute(context: Context, feature: Feature, action: SystemCommand): Boolean {
        if (!enabled(context, feature)) return false
        val ticket = generation
        return when (selected) {
            Provider.ROOT -> withContext(Dispatchers.IO) {
                ticket == generation && !SystemSafety.disabled(context) &&
                    SystemOptions.read(context, feature) && CommandRunner.root(action)
            }.also { ok ->
                if (!ok && ticket == generation) {
                    disconnect()
                    root = AccessState.ERROR
                }
            }
            Provider.SHIZUKU -> ShizukuBridge.execute(context, action).also {
                if (!it) detect(context.applicationContext)
            }
            null -> false
        }
    }

    suspend fun stop(context: Context, packageName: String): Boolean {
        if (!stopEnabled(context) || !SystemCommand.validPackage(packageName) || packageName == context.packageName) return false
        val ticket = generation
        return commands.withLock {
            val valid = withContext(Dispatchers.IO) {
                runCatching {
                    val pm = context.packageManager
                    val info = pm.getApplicationInfo(packageName, 0)
                    info.uid != Process.myUid() && UserHandle.getUserHandleForUid(info.uid) == Process.myUserHandle() &&
                        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
                        pm.getLaunchIntentForPackage(packageName) != null
                }.getOrDefault(false)
            }
            val ok = valid && ticket == generation &&
                execute(context, Feature.STOP, SystemCommand.Stop(Process.myUid() / 100000, packageName))
            result(R.string.integration_stop, ok)
            ok
        }
    }

    suspend fun change(context: Context, radio: Radio, target: Boolean): Boolean {
        val ticket = generation
        return commands.withLock {
            val action = if (radio == Radio.WIFI) SystemCommand.Wifi(target) else SystemCommand.Bluetooth(target)
            val ok = ticket == generation && execute(context, Feature.DIRECT, action) && awaitState(context, radio, target)
            result(radio.label, ok)
            ok
        }
    }

    fun batterySaver(context: Context): Boolean? =
        runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode }.getOrNull()

    suspend fun checkDataSaver(context: Context, ticket: Int) = withSavers(context, ticket) { check(Saver.DATA) }

    suspend fun changeSaver(context: Context, ticket: Int, saver: Saver, target: Boolean): SaverChange? =
        withSavers(context, ticket) { change(saver, target) }?.also {
            result(if (saver == Saver.BATTERY) R.string.power_battery else R.string.power_data, it.ok)
        }

    private suspend fun <T> withSavers(context: Context, ticket: Int, action: suspend SaverControls.() -> T): T? {
        fun allowed() = ticket == rootTicket && !SystemSafety.disabled(context)
        if (!allowed()) return null
        return commands.withLock {
            withContext(Dispatchers.IO) {
                SaverControls(
                    allowed = { isActive && allowed() },
                    battery = { batterySaver(context) },
                    execute = { runInterruptible { CommandRunner.saver(it) } },
                ).action()
            }.takeIf { allowed() }
        }
    }

    private suspend fun awaitState(context: Context, radio: Radio, target: Boolean): Boolean {
        repeat(16) {
            delay(250)
            if (radio.state(context) == target) return true
        }
        return false
    }
}
