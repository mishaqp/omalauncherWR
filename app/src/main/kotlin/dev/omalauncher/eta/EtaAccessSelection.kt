package dev.omalauncher.eta

internal data class EtaAccessSelection(
    val pending: EtaAccessGrant? = null,
    val error: Int? = null,
) {
    val allowsSending get() = pending == null

    fun select(mode: EtaAccessMode, current: EtaAccessGrant, running: Boolean): EtaAccessSelection {
        val existing = if (running) current.afterTask() else current
        return EtaAccessSelection(if (existing.mode == mode && existing.validScope) existing else EtaAccessGrant(mode))
    }

    fun withScope(scope: EtaAccessScope) = EtaAccessSelection(
        pending?.let { if (it.mode.android) EtaAccessGrant(it.mode) else it.copy(scope = scope) },
    )

    fun confirmable(canChange: Boolean) = pending?.takeIf { canChange && it.validScope }

    fun finish(error: Int?) = if (error == null) EtaAccessSelection() else copy(error = error)
}

internal fun EtaAccessGrant.afterSaving(left: Boolean, revoked: Boolean) = when {
    revoked -> EtaAccessGrant()
    left -> afterLeaving()
    else -> this
}
