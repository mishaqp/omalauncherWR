package dev.omalauncher.androidwindow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayTaskTest {
    private val binder = Any()
    private fun task(
        root: Int = 42,
        leaf: Int? = 42,
        uid: Int? = 10001,
        base: String? = "notes",
        top: String? = "notes",
        token: Any? = binder,
    ) = DisplayTask(root, top, base, leaf, uid, token)

    @Test fun launchRequiresOneTaskOfTheRequestedApp() {
        assertTrue(task().matchesLaunch("notes", 10001))
        assertFalse(task(leaf = null).matchesLaunch("notes", 10001))
        assertFalse(task(uid = 10002).matchesLaunch("notes", 10001))
        assertFalse(task(base = "mail").matchesLaunch("notes", 10001))
    }

    @Test fun aSecondDocumentOrReusedIdCannotReplaceTheOwner() {
        val owner = task()
        assertTrue(owner.sameTask(task()))
        assertFalse(owner.sameTask(task(root = 43)))
        assertFalse(owner.sameTask(task(leaf = 43)))
        assertFalse(owner.sameTask(task(token = Any())))
        assertFalse(owner.sameTask(task(uid = 10002)))
        assertFalse(owner.sameTask(task(base = "mail")))
    }

    @Test fun returningToThePhoneRequiresTheOwnersActivityOnTop() {
        val owner = task()
        assertTrue(owner.canReturn(task()))
        assertTrue(owner.sameTask(task(top = "picker")))
        assertFalse(owner.canReturn(task(top = "picker")))
        assertFalse(owner.canReturn(task(top = null)))
    }

    @Test fun recoveryRequiresTheOriginalSingleRootIdentityEvenWhenHidden() {
        assertTrue(task(top = null).matchesRecovery(42, "notes", 10001))
        assertFalse(task(leaf = null).matchesRecovery(42, "notes", 10001))
        assertFalse(task(leaf = 43).matchesRecovery(42, "notes", 10001))
        assertFalse(task(root = 43).matchesRecovery(42, "notes", 10001))
        assertFalse(task(token = null).matchesRecovery(42, "notes", 10001))
        assertFalse(task().matchesRecovery(42, "mail", 10001))
        assertFalse(task().matchesRecovery(42, "notes", 10002))
    }

    @Test fun olderStackApisStillCheckBothStackAndLeaf() {
        val owner = task(root = 6, token = null, uid = null, base = null)
        assertTrue(owner.canReturn(task(root = 6, token = null, uid = null)))
        assertFalse(owner.canReturn(task(root = 6, leaf = 50, token = null, uid = null)))
        assertFalse(owner.canReturn(task(root = 7, token = null, uid = null)))
    }

    @Test fun anExternalActivityOrASecondWindowKeepsTheTaskInTheTileUntilRetry() {
        val notes = task()
        var moves = 0
        for (stack in listOf(listOf(task(top = "picker")), listOf(task(top = null)),
            listOf(task(), task(root = 43)), listOf(task(token = Any())), listOf(task(uid = 10002)))) {
            assertFalse(notes.returnVerified({ stack }, { moves++ }, { listOf(notes) }))
        }
        assertEquals(0, moves)
        var source = listOf(notes)
        assertTrue(notes.returnVerified({ source }, { id ->
            assertEquals(42, id)
            moves++
            source = emptyList()
        }, { listOf(task(root = 99), task()) }))
        assertEquals(1, moves)
    }

    @Test fun aMoveIsNotAConfirmationWithoutTheSameTaskOnThePhone() {
        val notes = task()
        for (phone in listOf(emptyList(), listOf(task(root = 43)), listOf(task(leaf = 44)),
            listOf(task(token = Any())), listOf(task(uid = 10002)), listOf(task(base = "mail")))) {
            var source = listOf(notes)
            assertFalse(notes.returnVerified({ source }, { source = emptyList() }, { phone }))
        }
        assertFalse(notes.returnVerified({ listOf(notes) }, {}, { listOf(notes) }))
        assertTrue(notes.returnVerified({ emptyList() }, { error("already on phone") }, { listOf(notes) }))
    }
}
