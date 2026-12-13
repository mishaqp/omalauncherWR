package dev.omalauncher.ui.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerInteractionTest {
    @Test fun motionInterruptsTheFullQuietPeriod() = runBlocking {
        withTimeout(3_000) {
            val idle = Channel<Boolean>()
            val started = Channel<CompletableDeferred<Unit>>(Channel.UNLIMITED)
            val interrupted = CompletableDeferred<Unit>()
            val prep = async {
                awaitDrawerIdle(idle.receiveAsFlow(), { true }) {
                    val timer = CompletableDeferred<Unit>()
                    started.send(timer)
                    try {
                        timer.await()
                    } finally {
                        if (!timer.isCompleted) interrupted.complete(Unit)
                    }
                }
            }
            idle.send(false)
            idle.send(true)
            val initial = started.receive()
            idle.send(false)
            interrupted.await()
            initial.complete(Unit)
            assertFalse(prep.isCompleted)
            idle.send(true)
            started.receive().complete(Unit)
            prep.await()
        }
    }

    @Test fun staleReadinessOnTheLastFrameCannotPrepare() = runBlocking {
        withTimeout(3_000) {
            val idle = Channel<Boolean>()
            var checks = 0
            val rejected = CompletableDeferred<Unit>()
            val prep = async {
                awaitDrawerIdle(idle.receiveAsFlow(), {
                    if (++checks == 1) rejected.complete(Unit)
                    checks > 1
                }) {}
            }
            idle.send(true)
            rejected.await()
            assertFalse(prep.isCompleted)
            idle.send(false)
            idle.send(true)
            prep.await()
            assertEquals(2, checks)
        }
    }

    @Test fun openingOrReplacingADrawerCancelsPendingWork() = runBlocking {
        withTimeout(3_000) {
            val idle = Channel<Boolean>()
            val started = CompletableDeferred<Unit>()
            val timer = CompletableDeferred<Unit>()
            val prep = async {
                awaitDrawerIdle(idle.receiveAsFlow(), { true }) {
                    started.complete(Unit)
                    timer.await()
                }
            }
            idle.send(true)
            started.await()
            prep.cancelAndJoin()
            timer.complete(Unit)
            assertTrue(prep.isCancelled)
        }
    }

    @Test fun keyboardFollowsTheSameDecisionAsTheReleasedDrawer() {
        assertTrue(drawerSettlesOpen(.1f, -900f, false))
        assertFalse(drawerSettlesOpen(.9f, 900f, true))
        assertTrue(drawerSettlesOpen(.8f, 100f, false))
        assertFalse(drawerSettlesOpen(.1f, 100f, false))
        assertTrue(drawerSettlesOpen(.6f, 0f, true))
        assertFalse(drawerSettlesOpen(.6f, 0f, false))
        assertFalse(drawerSettlesOpen(.03f, 0f, true))
    }
}
