package dev.omalauncher.eta

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_NETWORK_SAMPLE_LIMIT = 24

internal enum class EtaNetworkRecovery { Started, Retry, CheckingReply, Waiting, Resuming, Blocked, Failure, Finished }

internal enum class EtaNetworkTransport { Wifi, Cellular, Vpn, Ethernet, Other }

internal data class EtaNetworkSignal(
    val status: EtaNetworkStatus = EtaNetworkStatus.Unknown,
    val transport: EtaNetworkTransport? = null,
    val validated: Boolean? = null,
    val changed: Boolean = false,
)

internal data class EtaNetworkSample(
    val elapsedMs: Long,
    val event: EtaNetworkRecovery,
    val signal: EtaNetworkSignal,
    val issue: EtaDiagnosticsIssue? = null,
    val connection: EtaCodexConnectionError? = null,
) {
    fun json() = JSONObject().put("elapsed_ms", elapsedMs).put("event", event.name)
        .put("status", signal.status.name).putOpt("transport", signal.transport?.name)
        .putOpt("validated", signal.validated).putOpt("network_changed", true.takeIf { signal.changed })
        .putOpt("issue", issue?.name).putOpt("code", connection?.code?.wire).putOpt("http_status", connection?.httpStatus)
        .putOpt("detail", connection?.detail?.wire)

    companion object {
        fun decode(rows: JSONArray?, elapsedMs: Long): List<EtaNetworkSample> {
            if (rows == null || rows.length() > ETA_NETWORK_SAMPLE_LIMIT) return emptyList()
            return buildList<EtaNetworkSample> {
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val at = row.optLong("elapsed_ms", -1)
                    if (at !in (lastOrNull()?.elapsedMs ?: 0L)..elapsedMs) continue
                    val event = EtaNetworkRecovery.entries.firstOrNull { it.name == row.opt("event") } ?: continue
                    val status = EtaNetworkStatus.entries.firstOrNull { it.name == row.opt("status") } ?: continue
                    val transport = EtaNetworkTransport.entries.firstOrNull { it.name == row.opt("transport") }
                    val signal = EtaNetworkSignal(status, transport, row.opt("validated") as? Boolean, row.opt("network_changed") == true)
                    val issue = EtaDiagnosticsIssue.entries.firstOrNull { it.name == row.opt("issue") }
                    val error = EtaCodexConnectionError.decode(row.opt("code"), row.opt("http_status"), row.opt("detail"))
                    add(EtaNetworkSample(at, event, signal, issue, error))
                }
            }
        }
    }
}

internal class EtaNetworkTrace(startedMs: Long = 0, private val signal: () -> EtaNetworkSignal) {
    private val start = EtaNetworkSample(startedMs, EtaNetworkRecovery.Started, signal())
    private var samples = emptyList<EtaNetworkSample>()
    private var retries = 0
    private var checking = false
    private var failure: EtaCodexConnectionError? = null

    fun mark(
        at: Long, event: EtaNetworkRecovery, issue: EtaDiagnosticsIssue? = null, error: EtaCodexConnectionError? = null,
    ): List<EtaNetworkSample> {
        val sample = EtaNetworkSample(at, event, signal(), issue, error)
        samples = when {
            samples.isEmpty() -> listOf(start, sample)
            samples.size >= ETA_NETWORK_SAMPLE_LIMIT -> listOf(start) + samples.drop(2) + sample
            else -> samples + sample
        }
        return samples
    }

    fun observe(run: EtaDiagnosticRun, checkingReply: Boolean): EtaDiagnosticRun {
        if (run.retryCount > retries) mark(run.elapsedMs, EtaNetworkRecovery.Retry, run.retryIssue, run.lastRetryConnection)
        if (checkingReply && !checking) mark(run.elapsedMs, EtaNetworkRecovery.CheckingReply)
        if (run.outcome == null && run.failureConnection != null && run.failureConnection != failure) {
            mark(run.elapsedMs, EtaNetworkRecovery.Failure, run.issue, run.failureConnection)
        }
        retries = run.retryCount
        checking = checkingReply
        failure = run.failureConnection
        if (run.outcome != null && (samples.isNotEmpty() || run.failureConnection != null || run.issue == EtaDiagnosticsIssue.Network)) {
            mark(run.elapsedMs, EtaNetworkRecovery.Finished, run.issue, run.failureConnection)
        }
        return if (samples.isEmpty()) run else run.copy(networkTimeline = samples,
            lastRetryConnection = run.lastRetryConnection?.summary(), failureConnection = run.failureConnection?.summary())
    }

    companion object {
        fun android(context: Context, began: Long): EtaNetworkTrace {
            val manager = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            var previous: Network? = null
            var sampled = false
            return EtaNetworkTrace((SystemClock.elapsedRealtime() - began).coerceAtLeast(0)) {
                runCatching {
                    if (manager == null) return@runCatching EtaNetworkSignal()
                    val network = manager.activeNetwork
                    val changed = sampled && previous != network
                    previous = network
                    sampled = true
                    if (network == null) return@runCatching EtaNetworkSignal(EtaNetworkStatus.Offline, changed = changed)
                    val caps = manager.getNetworkCapabilities(network) ?: return@runCatching EtaNetworkSignal(changed = changed)
                    val transport = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> EtaNetworkTransport.Vpn
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> EtaNetworkTransport.Wifi
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> EtaNetworkTransport.Cellular
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> EtaNetworkTransport.Ethernet
                        else -> EtaNetworkTransport.Other
                    }
                    EtaNetworkSignal(caps.etaNetworkStatus(), transport, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED), changed)
                }.getOrDefault(EtaNetworkSignal())
            }
        }
    }
}
