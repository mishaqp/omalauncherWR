package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemCommandTest {
    @Test
    fun onlyTypedRadioCommandsAndPackageStopsRoundTrip() {
        val actions = listOf(
            SystemCommand.Wifi(true), SystemCommand.Wifi(false),
            SystemCommand.Bluetooth(true), SystemCommand.Bluetooth(false),
            SystemCommand.Stop(10, "com.example_1.notes"),
        )
        for (command in actions) {
            assertEquals(command, SystemCommand.decode(command.encode()))
            assertEquals("/system/bin/cmd", command.argv().first())
            assertTrue(command.argv().drop(1).all { Regex("[A-Za-z0-9._-]+").matches(it) })
        }
        assertEquals(
            listOf("/system/bin/cmd", "activity", "force-stop", "--user", "10", "com.example_1.notes"),
            actions.last().argv(),
        )
    }

    @Test
    fun malformedPackagesCannotIntroduceArguments() {
        for (pkg in listOf("", "com", "com..one", ".app", "com.", "com.1", "c.é", "a.b\n", "a.b --user 0",
            "x.y;id", "a.b|ls", "a.b\u0000", "a.b:c", "a." + "a".repeat(254))) {
            assertNull(SystemCommand.decode("stop:0:$pkg"))
            assertTrue(runCatching { SystemCommand.Stop(0, pkg) }.isFailure)
        }
    }

    @Test
    fun profilesAndOpcodeAreStrict() {
        for (user in listOf("", "-1", "+0", "01", " 2", "21475", "4000000000", "all", "current")) {
            assertNull(SystemCommand.decode("stop:$user:com.example"))
        }
        for (raw in listOf("", "su", "wifi+ ", "bt+\n", "stop:0", "cmd:0:a.b", "wifi+;id")) {
            assertNull(SystemCommand.decode(raw))
        }
    }

    @Test
    fun unknownRadioStateIsNotTreatedAsOff() {
        assertNull(radioState(false, -1))
        assertNull(radioState(true, -1))
        assertNull(radioState(false, 2))
        assertEquals(true, radioState(true, 2))
        assertEquals(false, radioState(true, 3))
        assertEquals(true, radioState(false, 1))
        assertEquals(false, radioState(false, 0))
    }
}
