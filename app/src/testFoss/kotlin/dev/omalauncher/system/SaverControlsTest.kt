package dev.omalauncher.system

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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

    @Test fun aReadCompletedAfterDisconnectIsDiscarded() = runBlocking {
        var connected = true
        val control = SaverControls({ connected }, { false }) {
            connected = false
            "Restrict background status: enabled"
        }
        assertNull(control.check(Saver.DATA))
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
        assertEquals(SaverChange(true, true), control.change(Saver.BATTERY, true))
        assertTrue(mode)
        assertEquals(SaverChange(false, true), control.change(Saver.BATTERY, false))
        assertFalse(mode)
    }

    @Test fun successfulExitAloneDoesNotMeanBatterySaverChanged() = runBlocking {
        var reads = 0
        val control = SaverControls({ true }, { reads++; false }) { "" }
        assertEquals(SaverChange(false, false), control.change(Saver.BATTERY, true))
        assertEquals(10, reads)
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
        assertEquals(false, control.check(Saver.DATA))
        assertEquals(SaverChange(true, true), control.change(Saver.DATA, true))
        assertEquals(true, control.check(Saver.DATA))
        assertEquals(SaverChange(false, true), control.change(Saver.DATA, false))
        assertEquals(false, control.check(Saver.DATA))
        assertEquals(7, calls.count { it.contains(" get ") })
    }

    @Test fun neitherMissingNorAmbiguousStatusIsOff() = runBlocking {
        for (output in listOf(null, "", "enabled", "Restrict background status: disabled\nenabled")) {
            val control = SaverControls({ true }, { null }) {
                assertEquals("/system/bin/cmd netpolicy get restrict-background", it.command)
                output
            }
            assertNull(control.check(Saver.DATA))
            assertEquals(SaverChange(null, false), control.change(Saver.DATA, true))
            assertEquals(SaverChange(null, false), control.change(Saver.BATTERY, true))
        }
    }

    @Test fun losingAccessAfterTheReadPreventsTheWrite() = runBlocking {
        var connected = true
        val control = SaverControls({ connected }, { false }) {
            assertTrue(connected)
            connected = false
            "Restrict background status: disabled"
        }
        assertEquals(SaverChange(null, false), control.change(Saver.DATA, true))
        assertFalse(connected)
        assertNull(control.check(Saver.DATA))
        assertEquals(SaverChange(null, false), control.change(Saver.BATTERY, true))
    }

    @Test fun alreadyAtTheRequestedStateDoesNotWrite() = runBlocking {
        val control = SaverControls({ true }, { true }) { error("unexpected write") }
        assertEquals(SaverChange(true, true), control.change(Saver.BATTERY, true))
    }

    @Test fun dataSaverCanRejectTheWriteOrRemainUnchanged() = runBlocking {
        for (result in listOf(null, "")) {
            val calls = mutableListOf<SaverCommand>()
            val control = SaverControls({ true }, { false }) {
                calls.add(it)
                if (it == SaverCommand.DATA_STATUS) "Restrict background status: disabled" else result
            }
            assertEquals(SaverChange(false, false), control.change(Saver.DATA, true))
            assertEquals(listOf(SaverCommand.DATA_STATUS, SaverCommand.DATA_ON, SaverCommand.DATA_STATUS), calls)
        }
    }

    @Test fun aFailedCommandStillReportsTheObservedMode() = runBlocking {
        var enabled = false
        val control = SaverControls({ true }, { enabled }) {
            enabled = true
            null
        }
        assertEquals(SaverChange(true, false), control.change(Saver.BATTERY, true))
    }

    @Test fun unreadableVerificationDoesNotReuseTheOldOrRequestedState() = runBlocking {
        var initial = true
        val control = SaverControls({ true }, { error("unexpected battery read") }) {
            when (it) {
                SaverCommand.DATA_STATUS -> if (initial) "Restrict background status: enabled" else null
                SaverCommand.DATA_OFF -> {
                    initial = false
                    ""
                }
                else -> error(it)
            }
        }
        assertEquals(SaverChange(null, false), control.change(Saver.DATA, false))
    }

    @Test fun disconnectingDuringTheWriteSkipsVerification() = runBlocking {
        var connected = true
        val control = SaverControls({ connected }, { error("unexpected battery read") }) {
            assertTrue(connected)
            if (it == SaverCommand.DATA_STATUS) "Restrict background status: disabled" else {
                connected = false
                ""
            }
        }
        assertEquals(SaverChange(null, false), control.change(Saver.DATA, true))
        assertFalse(connected)
    }

    @Test fun aBatteryReadFinishingAfterDisconnectCannotReportSuccess() = runBlocking {
        var connected = true
        var written = false
        val control = SaverControls({ connected }, {
            if (written) connected = false
            written
        }) {
            written = true
            ""
        }
        assertEquals(SaverChange(null, false), control.change(Saver.BATTERY, true))
        assertTrue(written)
    }

    @Test fun cancellingACheckPreventsLaterCommands() = runBlocking {
        val commands = mutableListOf<SaverCommand>()
        val control = SaverControls({ true }, { false }) {
            commands.add(it)
            awaitCancellation()
        }
        val change = launch(start = CoroutineStart.UNDISPATCHED) { control.change(Saver.DATA, true) }
        change.cancelAndJoin()
        assertEquals(listOf(SaverCommand.DATA_STATUS), commands)
    }
}
