package dev.omalauncher.eta

internal enum class EtaImageDelivery { Sending, Sent }

internal data class EtaRunTelemetry(
    val began: Long,
    val ended: Long? = null,
    val outcome: EtaRunOutcome? = null,
    val firstReply: Long? = null,
    val round: Int = 0,
    val phase: EtaPhase = EtaPhase.Requesting,
    val toolCount: Int = 0,
    val summary: String = "",
    val image: EtaImageDelivery? = null,
)
