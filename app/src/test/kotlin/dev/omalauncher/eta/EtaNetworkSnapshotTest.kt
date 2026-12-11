package dev.omalauncher.eta

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class EtaNetworkSnapshotTest {
    @Test fun aQuickReconnectOffersTheSameMessageAgainEvenIfTheObserverMissesTheOfflineState() = runBlocking {
        val connected = EtaNetworkSnapshot().observe(EtaNetworkStatus.Available)
        val network = MutableStateFlow(connected)
        val observations = mutableListOf<EtaNetworkSnapshot>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            network.filter { it.status == EtaNetworkStatus.Available }.take(2).toList(observations)
        }

        network.value = network.value.observe(EtaNetworkStatus.Offline)
        network.value = network.value.observe(EtaNetworkStatus.Available)
        network.value = network.value.observe(EtaNetworkStatus.Available)
        withTimeout(1_000) { observer.join() }

        assertEquals(listOf(connected.generation, connected.generation + 1), observations.map { it.generation })
        assertEquals(observations.last(), network.value.observe(EtaNetworkStatus.Available))
    }
}
