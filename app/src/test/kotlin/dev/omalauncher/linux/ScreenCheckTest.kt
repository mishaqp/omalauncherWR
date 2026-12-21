package dev.omalauncher.linux

import dev.omalauncher.linux.ScreenCommandsTest.FakeScreen
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScreenCheckTest {
    private val app = ScreenApp("org.example", "Drafts")
    private val phone = FakeScreen(app)
    private var service: ScreenControl = phone
    private var approvals = 0
    private var approve = true
    private val commands = ScreenCommands(true, { service }, { fail("Unexpected mutation"); ScreenAnswer.No },
        { _, _ -> null }, guestApproval = { _, _ -> approvals++; approve })

    private fun run(vararg args: String) = runBlocking {
        commands.run(listOf("check", app.pkg) + args.toList()).text
    }

    private fun state(vararg args: String): String {
        val raw = run(*args)
        assertTrue(raw, raw.startsWith("ok\n"))
        assertFalse(raw, raw.contains("private"))
        return JSONObject(raw.substringAfter('\n')).getString("state")
    }

    @Test fun checksReadOnlyTheExpectedAppAndNeverRepeatAnAction() {
        phone.extra = listOf(
            ScreenNode("Switch", "private text", "", "enabled", listOf(0, 0, 12, 12), checked = true),
            ScreenNode("SeekBar", "", "", "volume", listOf(0, 16, 20, 20), range = ScreenRange(0f, 10f, 3f)),
            ScreenNode("EditText", "private", "", "draft", listOf(0, 20, 12, 24), edit = true),
        )
        assertEquals("matched", state("visible", "private text"))
        assertEquals("matched", state("visible", "enabled"))
        assertEquals("not_observed", state("visible", "priv"))
        assertEquals("matched", state("focus", "1"))
        assertEquals("matched", state("checked", "2"))
        assertEquals("not_observed", state("unchecked", "2"))
        assertEquals("matched", state("range", "3", "3"))
        assertEquals("not_observed", state("range", "3", "4"))
        assertEquals("matched", state("field", "4", "private"))
        assertEquals("not_observed", state("field", "4", "wrong"))
        assertEquals(10, approvals)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun neverGuessWhenMatchesAreAmbiguousOrInputIsInvalid() {
        phone.extra = listOf(ScreenNode("Text", "Send", "", "next", listOf(0, 1, 2, 3)))
        assertEquals("ambiguous", state("visible", "Send"))
        for (invalid in listOf(listOf("visible", " "), listOf("visible", "x", "y"), listOf("range", "2", "NaN"),
            listOf("tap", "1"), listOf("field", "-1", "abc"), listOf("checked"))) {
            assertTrue(run(*invalid.toTypedArray()).startsWith("usage:"))
        }
        assertTrue(phone.done.isEmpty())
    }

    @Test fun withheldOrRevokedDuringReadCannotReturnAnObservation() {
        approve = false
        assertTrue(run("focus", "1").startsWith("denied:"))
        assertEquals(0, phone.reads)
        approve = true
        phone.withheld = "Secure"
        assertTrue(run("focus", "1").startsWith("denied:"))
        phone.withheld = null
        phone.app = app.copy(pkg = "different.package")
        assertTrue(run("focus", "1").startsWith("denied:"))
        phone.app = app
        service = object : ScreenControl by phone {
            override suspend fun read() = phone.read().also { phone.lockedNow = true }
        }
        assertTrue(run("focus", "1").startsWith("denied:"))
        assertTrue(phone.done.isEmpty())
    }

    @Test fun checksKeepSparseNodeIdsAndFailClosedOnPartialOrUnapprovedReads() = runBlocking {
        val view = requireNotNull(phone.read()).copy(ids = listOf(14, 53))
        val check = ScreenCheck("focus", 53)
        assertEquals("matched", check.state(view))
        assertEquals("not_observed", ScreenCheck("focus", 1).state(view))
        assertEquals("partial", check.state(view.copy(cut = true)))
        val unapproved = ScreenCommands(true, { phone }, { ScreenAnswer.Yes }, { _, _ -> null })
        assertTrue(unapproved.run(listOf("check", app.pkg, "focus", "1")).text.startsWith("denied:"))
        assertTrue(phone.done.isEmpty())
    }
}
