package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaAccessSelectionTest {
    private val saved = EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Always)
    private val once = EtaAccessGrant(EtaAccessMode.Android)

    @Test fun canPreparePermissionsDuringATurnButOnlyConfirmWhenIdle() {
        val editing = EtaAccessSelection().select(EtaAccessMode.Android, EtaAccessGrant(), running = true)
        assertEquals(EtaAccessGrant(EtaAccessMode.Android), editing.pending)
        val chosen = editing.withScope(EtaAccessScope.Always)
        assertNull(chosen.confirmable(canChange = false))
        assertEquals(once, chosen.confirmable(canChange = true))
        assertEquals(once, editing.withScope(EtaAccessScope.Chat).pending)
        assertNull(EtaAccessSelection(once.copy(scope = EtaAccessScope.Always)).confirmable(true))
    }

    @Test fun aFailedCheckKeepsTheChoiceAndDurationForAnExplicitRetry() {
        val selected = EtaAccessSelection().select(EtaAccessMode.Android, saved, running = false)
        val failed = selected.finish(error = 23)
        assertEquals(23, failed.error)
        assertEquals(once, failed.pending)
        assertNull(failed.confirmable(canChange = false))
        assertEquals(once, failed.confirmable(canChange = true))
        assertEquals(EtaAccessSelection(), failed.finish(error = null))
    }

    @Test fun selectingAnotherModeDoesNotCopyAnAlwaysGrantOrAnError() {
        val old = EtaAccessSelection(saved, error = 23)
        val changed = old.select(EtaAccessMode.Arch, saved.copy(mode = EtaAccessMode.Auto), running = false)
        assertEquals(EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Task), changed.pending)
        assertNull(changed.error)
    }

    @Test fun queuedMessagesWaitUntilAPendingDowngradeIsResolved() {
        val editing = EtaAccessSelection().select(EtaAccessMode.ReadOnly, saved, running = true)
        assertFalse(editing.allowsSending)
        assertFalse(editing.finish(error = 23).allowsSending)
        assertTrue(editing.finish(error = null).allowsSending)
        assertTrue(EtaAccessSelection().allowsSending)
    }

    @Test fun leavingWhileStorageCompletesKeepsOnlyCommittedPermanentAccess() {
        assertEquals(saved, saved.afterSaving(left = true, revoked = false))
        for (scope in listOf(EtaAccessScope.Task, EtaAccessScope.Chat)) {
            val temporary = saved.copy(scope = scope)
            assertEquals(EtaAccessGrant(), temporary.afterSaving(left = true, revoked = false))
            assertEquals(temporary, temporary.afterSaving(left = false, revoked = false))
        }
        assertEquals(EtaAccessGrant(), saved.afterSaving(left = true, revoked = true))
        assertEquals(EtaAccessGrant(), saved.afterSaving(left = false, revoked = true))
    }
}
