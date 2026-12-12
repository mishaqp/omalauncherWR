package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaConsoleStandbyTest {
    @Test fun onlyOneHiddenChatIsRetainedAndReturningCancelsItsExpiry() = runBlocking {
        val standby = EtaConsoleStandby(1_000)
        val released = mutableListOf<String>()
        val first = Any()
        val second = Any()
        standby.hide(this, first, { true }) { released += "first" }
        standby.hide(this, second, { true }) { released += "second" }
        assertEquals(listOf("first"), released)
        standby.show(first)
        standby.show(second)
        assertEquals(listOf("first"), released)
        assertFalse(standby.pending)
    }

    @Test fun memoryPressureBypassesGraceAndAnUnclaimedProcessExpires() = runBlocking {
        for (enoughMemory in listOf(false, true)) {
            val standby = EtaConsoleStandby(if (enoughMemory) 50 else 60_000)
            val released = CompletableDeferred<Unit>()
            standby.hide(this, Any(), { enoughMemory }) { released.complete(Unit) }
            withTimeout(3_000) { released.await() }
            assertFalse(standby.pending)
        }
    }
}
