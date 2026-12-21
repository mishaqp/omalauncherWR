package dev.omalauncher.eta

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.firstOrNull

internal enum class EtaNetworkStatus { Unknown, Offline, Available }

internal fun NetworkCapabilities.etaNetworkStatus() =
    if (hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
        EtaNetworkStatus.Available
    } else EtaNetworkStatus.Offline

internal data class EtaNetworkSnapshot(val status: EtaNetworkStatus = EtaNetworkStatus.Unknown, val generation: Long = 0) {
    fun observe(next: EtaNetworkStatus): EtaNetworkSnapshot = when {
        next == status -> this
        next == EtaNetworkStatus.Available -> EtaNetworkSnapshot(next, generation + 1)
        else -> copy(status = next)
    }
}

internal interface EtaNetworkMonitor {
    fun current(requireValidated: Boolean = false): EtaNetworkStatus
    suspend fun awaitConnection(requireValidated: Boolean = false)
}

internal class EtaAndroidNetwork(context: Context) : EtaNetworkMonitor {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    override fun current(requireValidated: Boolean): EtaNetworkStatus = runCatching {
        val connectivity = manager ?: return EtaNetworkStatus.Unknown
        val active = connectivity.activeNetwork ?: return EtaNetworkStatus.Offline
        val capabilities = connectivity.getNetworkCapabilities(active) ?: return EtaNetworkStatus.Unknown
        if (requireValidated && !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            EtaNetworkStatus.Offline
        } else capabilities.etaNetworkStatus()
    }.getOrDefault(EtaNetworkStatus.Unknown)

    override suspend fun awaitConnection(requireValidated: Boolean) {
        fun ready() = when (current(requireValidated)) {
            EtaNetworkStatus.Available -> true
            EtaNetworkStatus.Unknown -> !requireValidated
            EtaNetworkStatus.Offline -> false
        }
        while (!ready()) {
            if (changes().firstOrNull { ready() } != null) return
            delay(15_000)
        }
    }

    fun changes(): Flow<Unit> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) { trySend(Unit) }
        }
        val registered = manager?.let { runCatching { it.registerDefaultNetworkCallback(callback) }.isSuccess } == true
        trySend(Unit)
        if (!registered) close()
        awaitClose {
            if (registered) try {
                manager.unregisterNetworkCallback(callback)
            } catch (_: IllegalArgumentException) {
                return@awaitClose
            }
        }
    }.conflate()
}
