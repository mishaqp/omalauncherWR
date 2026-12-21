package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtaTaskHealthTest {
    private val run = EtaRunTelemetry(100)
    private val start = EtaTaskHealth(100)

    @Test fun offlinePhoneDoesNotMeanLocalProviderUnavailable() {
        val local = EtaConfig("fixture", "model", EtaProviderId.CUSTOM, baseUrl = "http://127.0.0.1:8080/v1")
        for (url in listOf(local.baseUrl, "http://localhost:9000", "http://[::1]:8000", "https://LOCALHOST/")) {
            assertEquals(true, local.copy(baseUrl = url).isLoopbackEndpoint)
        }
        assertEquals(false, local.copy(baseUrl = "https://localhost.example.com/v1").isLoopbackEndpoint)
        assertEquals(false, local.copy(provider = EtaProviderId.OPENAI).isLoopbackEndpoint)
    }

    @Test fun noUpdatesOnlyBecomesAnAlertAfterTwoMinutesOfUninterruptedSilence() {
        assertNull(start.status(120_099))
        assertEquals(EtaTaskSignal.Quiet, start.status(120_100))
        val toolOutput = start.progress(127_000, run, blocked = false)
        assertNull(toolOutput.status(240_000))
        assertEquals(EtaTaskSignal.Quiet, toolOutput.status(247_000))
    }

    @Test fun queuesApprovalsPausesAndBackoffNeverCountTowardSilence() {
        val parked = start.progress(3_000, run, blocked = true)
        assertNull(parked.status(900_000))
        val running = parked.progress(900_000, run, blocked = false)
        assertNull(running.status(901_000))
        val backoff = running.progress(902_000, run.copy(apiRetry = 1, retryAt = 1_300_000), blocked = false)
        assertNull(backoff.status(1_419_999))
        assertEquals(EtaTaskSignal.Quiet, backoff.status(1_420_000))
        assertNull(start.progress(500, run.copy(ended = 500), blocked = false).status(500_000))
    }

    @Test fun deviceReconnectionAndActualResponseRecoveryAreDifferentEvents() {
        val disconnected = start.network(500, EtaNetworkStatus.Offline)
        assertEquals(EtaTaskSignal.Offline, disconnected.status(1_000))
        val unknown = disconnected.network(1_200, EtaNetworkStatus.Unknown)
        assertEquals(EtaTaskSignal.Offline, unknown.status(1_500))
        val restored = unknown.network(2_000, EtaNetworkStatus.Available)
        assertEquals(EtaTaskSignal.Online, restored.status(2_000))
        assertNull(restored.status(20_000))
        val reply = restored.progress(22_000, run, blocked = false, response = true)
        assertEquals(EtaTaskSignal.Resumed, reply.status(22_500))
        assertNull(reply.progress(40_000, run, blocked = false, response = true).status(40_000))
        assertNull(start.network(300, EtaNetworkStatus.Available).status(301))
    }

    @Test fun bothApiAndCliRetriesNeedEvidenceBeforeReportingRecovery() {
        val api = run.copy(apiRetry = 1, retryIssue = EtaDiagnosticsIssue.Network)
        val cli = run.copy(codex = EtaCodexProgress(retrying = true), retryIssue = EtaDiagnosticsIssue.Network)
        for (retry in listOf(api, cli)) {
            val lost = start.progress(1_000, retry, blocked = false)
            assertEquals(EtaTaskSignal.Reconnecting, lost.status(1_200))
            val dispatched = lost.progress(5_000, run, blocked = false)
            assertNull(dispatched.status(5_001))
            assertEquals(EtaTaskSignal.Resumed, dispatched.progress(6_000, run, false, response = true).status(6_001))
        }
        val waiting = start.progress(2_000, run.copy(waitingForNetwork = true), false)
        assertEquals(EtaTaskSignal.Waiting, waiting.status(500_000))
        assertNull(waiting.progress(510_000, run, false).status(510_001))
    }
}
