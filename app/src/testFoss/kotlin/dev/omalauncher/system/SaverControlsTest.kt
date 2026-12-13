package dev.omalauncher.system

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaverControlsTest {
    @Test fun onlySmallCompleteRootRepliesAreAccepted() {
        assertEquals("0", commandReply("0\n".byteInputStream()))
        assertNull(commandReply("".byteInputStream()))
        assertNull(commandReply(("0" + " ".repeat(512)).byteInputStream()))
    }

    @Test fun aReadCompletedAfterDisconnectIsDiscarded() {
        var connected = true
        val control = SaverControls({ connected }, { false }) {
            connected = false
            "Restrict background status: enabled"
        }
        assertNull(control.checkData())
    }

    @Test fun batteryCommandsUseAndroidsModeNumbersAndVerifyTheResult() = runBlocking {
        var mode = false
        val control = SaverControls({ true }, { mode }) {
            mode = when (it.command) {
                "/system/bin/cmd power set-mode 1" -> true
                "/system/bin/cmd power set-mode 0" -> false
                else -> error(it)
            }
            ""
        }
        assertTrue(control.change(Saver.BATTERY, true))
        assertTrue(mode)
        assertTrue(control.change(Saver.BATTERY, false))
        assertFalse(mode)
    }

    @Test fun successfulExitAloneDoesNotMeanBatterySaverChanged() = runBlocking {
        var reads = 0
        val control = SaverControls({ true }, { reads++; false }) { "" }
        assertFalse(control.change(Saver.BATTERY, true))
        assertTrue(reads > 1)
    }

    @Test fun dataSaverRequiresARecognizedGlobalStatusBeforeAndAfterWriting() = runBlocking {
        var mode = "disabled"
        val calls = mutableListOf<String>()
        val control = SaverControls({ true }, { error("unexpected battery read") }) {
            calls.add(it.command)
            when (it.command) {
                "/system/bin/cmd netpolicy get restrict-background" -> return@SaverControls "Restrict background status: $mode"
                "/system/bin/cmd netpolicy set restrict-background true" -> mode = "enabled"
                "/system/bin/cmd netpolicy set restrict-background false" -> mode = "disabled"
                else -> error(it)
            }
            ""
        }
        assertTrue(calls.isEmpty())
        assertEquals(false, control.checkData())
        assertTrue(control.change(Saver.DATA, true))
        assertEquals(true, control.checkData())
        assertTrue(control.change(Saver.DATA, false))
        assertEquals(false, control.checkData())
        assertEquals(7, calls.count { it.contains(" get ") })
    }

    @Test fun neitherMissingNorAmbiguousStatusIsOff() = runBlocking {
        for (output in listOf(null, "", "enabled", "Restrict background status: disabled\nenabled")) {
            val control = SaverControls({ true }, { null }) {
                assertEquals("/system/bin/cmd netpolicy get restrict-background", it.command)
                output
            }
            assertNull(control.checkData())
            assertFalse(control.change(Saver.DATA, true))
            assertFalse(control.change(Saver.BATTERY, true))
        }
    }

    @Test fun losingAccessAfterTheReadPreventsTheWrite() = runBlocking {
        var connected = true
        val control = SaverControls({ connected }, { false }) {
            assertTrue(connected)
            connected = false
            "Restrict background status: disabled"
        }
        assertFalse(control.change(Saver.DATA, true))
        assertFalse(connected)
        assertNull(control.checkData())
        assertFalse(control.change(Saver.BATTERY, true))
    }

    @Test fun alreadyAtTheRequestedStateDoesNotWrite() = runBlocking {
        val control = SaverControls({ true }, { true }) { error("unexpected write") }
        assertTrue(control.change(Saver.BATTERY, true))
    }

    @Test fun dataSaverCanRejectTheWriteOrRemainUnchanged() = runBlocking {
        for (result in listOf(null, "")) {
            val control = SaverControls({ true }, { false }) {
                if (it.command.contains(" get ")) "Restrict background status: disabled" else result
            }
            assertFalse(control.change(Saver.DATA, true))
        }
    }
}
