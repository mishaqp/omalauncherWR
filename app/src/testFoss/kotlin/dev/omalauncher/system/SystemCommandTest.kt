package dev.omalauncher.system

import java.io.ByteArrayInputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemCommandTest {
    @Test(timeout = 2_000)
    fun anOpenPipeDoesNotBlockOrAuthenticateFromAnIncompleteReply() {
        PipedInputStream().use { input ->
            PipedOutputStream(input).use { writer ->
                writer.write("0\n".toByteArray())
                assertNull(commandReply(input, timeoutMillis = 100))
            }
        }
    }

    @Test
    fun repliesMustBeCompleteEvenWhenTheStreamReportsOnlyAPrefix() {
        fun reply(text: String, ready: Int) = commandReply(object : ByteArrayInputStream(text.toByteArray()) {
            override fun available() = minOf(super.available(), ready)
            override fun read(bytes: ByteArray, offset: Int, length: Int) = super.read(bytes, offset, minOf(length, 2))
        })
        val status = "Restrict background status: disabled"
        assertEquals(status, reply("$status\n", 0))
        assertEquals(status, reply(status, status.length))
        assertEquals("0\nerror", reply("0\nerror", 1))
        assertNull(reply("0" + " ".repeat(128), 1))
    }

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
