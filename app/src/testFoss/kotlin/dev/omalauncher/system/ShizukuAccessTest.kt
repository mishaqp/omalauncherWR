package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShizukuAccessTest {
    @Test
    fun noImplicitGrantOrDuplicateRequests() {
        val access = ShizukuAccess()
        assertEquals(AccessState.AVAILABLE, access.status(10))
        val id = requireNotNull(access.start(15))
        assertNull(access.start(16))
        access.complete(id + 1, true)
        assertEquals(AccessState.REQUESTING, access.status(20))
        access.complete(id, false)
        assertEquals(AccessState.DENIED, access.status(25))
        val retry = requireNotNull(access.start(30))
        access.complete(retry, true)
        assertEquals(AccessState.AVAILABLE, access.status(35))
    }

    @Test
    fun lostAndStaleRepliesCannotPreventRetry() {
        val access = ShizukuAccess()
        val old = requireNotNull(access.start(0))
        assertEquals(AccessState.AVAILABLE, access.status(60_000))
        val retry = requireNotNull(access.start(60_001))
        access.complete(old, false)
        assertEquals(AccessState.REQUESTING, access.status(60_002))
        access.reset()
        access.complete(retry, false)
        assertEquals(AccessState.AVAILABLE, access.status(60_003))
    }
}
