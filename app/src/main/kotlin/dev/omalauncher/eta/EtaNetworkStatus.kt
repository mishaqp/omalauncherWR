package dev.omalauncher.eta

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal enum class EtaNetworkStatus { Unknown, Offline, Available }

internal class EtaAndroidNetwork(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    fun current(): EtaNetworkStatus = runCatching {
        val connectivity = manager ?: return EtaNetworkStatus.Unknown
        val active = connectivity.activeNetwork ?: return EtaNetworkStatus.Offline
        val capabilities = connectivity.getNetworkCapabilities(active) ?: return EtaNetworkStatus.Unknown
        if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
            EtaNetworkStatus.Available
        } else EtaNetworkStatus.Offline
    }.getOrDefault(EtaNetworkStatus.Unknown)

    fun changes(): Flow<EtaNetworkStatus> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) { trySend(Unit) }
        }
        val registered = manager?.let { runCatching { it.registerDefaultNetworkCallback(callback) }.isSuccess } == true
        trySend(Unit)
        awaitClose {
            if (registered) try {
                manager.unregisterNetworkCallback(callback)
            } catch (_: IllegalArgumentException) {
                return@awaitClose
            }
        }
    }.conflate().map { current() }.distinctUntilChanged()
}
