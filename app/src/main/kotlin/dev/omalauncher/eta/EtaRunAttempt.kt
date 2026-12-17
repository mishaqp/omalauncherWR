package dev.omalauncher.eta

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal suspend fun etaRunAttempt(
    work: suspend () -> Unit,
    cancelled: () -> Unit,
    conflict: suspend () -> Unit,
    failed: (Exception) -> Unit,
    finish: suspend () -> Unit,
) {
    try {
        work()
    } catch (stop: CancellationException) {
        cancelled()
        throw stop
    } catch (_: EtaHistoryConflict) {
        conflict()
    } catch (failure: Exception) {
        failed(failure)
    } finally {
        withContext(NonCancellable) { finish() }
    }
}
