package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaNetworkSummaryTest {
    private val run = EtaDiagnosticRun.capture("1.0", 1, 37, EtaConsoleAgent.Codex, null, EtaRunTelemetry(0L), null)
    private val waiting = EtaNetworkSample(10L, EtaNetworkRecovery.Waiting, EtaNetworkSignal())
    private val resumed = EtaNetworkSample(20L, EtaNetworkRecovery.Resuming, EtaNetworkSignal(changed = true))

    @Test fun onlySuccessfulCompletionConfirmsAnAutomaticResume() {
        val pending = run.copy(networkTimeline = listOf(waiting))
        assertEquals(listOf(R.string.eta_network_waiting), pending.networkSummary())
        assertEquals(listOf(R.string.eta_network_stopped), pending.copy(outcome = EtaRunOutcome.Stopped).networkSummary())
        val continued = run.copy(networkTimeline = listOf(waiting, resumed, resumed.copy(event = EtaNetworkRecovery.Finished)))
        val request = listOf(R.string.eta_network_requested, R.string.eta_network_changed)
        assertEquals(request, continued.networkSummary())
        assertEquals(request, continued.copy(outcome = EtaRunOutcome.Paused).networkSummary())
        assertEquals(listOf(R.string.eta_network_completed, R.string.eta_network_changed),
            continued.copy(outcome = EtaRunOutcome.Completed).networkSummary())
    }

    @Test fun aLaterBlockOverridesTheRequestAndOtherProvidersGetNoCodexStatus() {
        val blocked = run.copy(networkTimeline = listOf(resumed, resumed.copy(event = EtaNetworkRecovery.Blocked)))
        assertEquals(listOf(R.string.eta_network_stopped, R.string.eta_network_changed), blocked.networkSummary())
        assertTrue(blocked.copy(cli = null).networkSummary().isEmpty())
        assertTrue(run.networkSummary().isEmpty())
        assertTrue(run.copy(networkTimeline = listOf(waiting.copy(event = EtaNetworkRecovery.Retry))).networkSummary().isEmpty())
    }
}
