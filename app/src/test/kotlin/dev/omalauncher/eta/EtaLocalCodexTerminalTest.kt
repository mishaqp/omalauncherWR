package dev.omalauncher.eta

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaLocalCodexTerminalTest {
    @get:Rule val temp = TemporaryFolder()

    private val chat = "668f6596-13ca-4677-98aa-634287a28b1e"
    private val thread = "0194ef06-2c7d-774f-8db7-83b41d4b28be"
    private val bin get() = File(temp.root, "bin")
    private val calls get() = File(temp.root, "calls")
    private val ready get() = File(temp.root, "ready")

    private fun installCodex() {
        bin.mkdirs()
        val cli = File(bin, "codex")
        cli.writeText(
            """
            #!/bin/sh
            {
                printf 'call\n%s\n' "${'$'}PWD"
                for arg do printf '%s\n' "${'$'}arg"; done
            } >> "${'$'}CALLS"
            if [ "${'$'}HOLD" = yes ]; then : > "${'$'}READY"; IFS= read -r answer; fi
            exit "${'$'}{EXIT_STATUS:-0}"
            """.trimIndent(),
        )
        assertTrue(cli.setExecutable(true))
    }

    private fun codexCommand(conversation: String, directory: String?, resume: String?) =
        etaConsoleTerminalCommand(conversation, directory, EtaConsoleAgent.Codex, resume)

    private fun start(
        command: String,
        hold: Boolean = false,
        exitStatus: Int = 0,
        extraEnv: Map<String, String> = emptyMap(),
    ): Process {
        assumeTrue(File("/bin/bash").canExecute() && File("/usr/bin/flock").canExecute())
        val script = command.replace("/root/.local/state/omalauncher/eta-codex-locks", File(temp.root, "locks").path)
        return ProcessBuilder("/bin/bash", "-c", script)
            .redirectErrorStream(true)
            .apply {
                environment().putAll(
                    mapOf(
                        "PATH" to "${bin.absolutePath}:/usr/bin:/bin",
                        "CALLS" to calls.absolutePath,
                        "READY" to ready.absolutePath,
                        "HOLD" to if (hold) "yes" else "no",
                        "EXIT_STATUS" to exitStatus.toString(),
                    ),
                )
                environment().putAll(extraEnv)
            }.start()
    }

    private fun status(process: Process): Int {
        try {
            assertTrue("Codex command did not finish", process.waitFor(5, TimeUnit.SECONDS))
            return process.exitValue()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    @Test fun resumesOnlyThePersistedThreadInTheQuotedWorkspace() {
        installCodex()
        val cwd = temp.newFolder("widget's \$(echo example)")
        val command = codexCommand(chat, cwd.absolutePath, thread)
        assertEquals(19, status(start(command, exitStatus = 19)))
        assertEquals(listOf("call", cwd.absolutePath, "resume", thread), calls.readLines())
    }

    @Test fun freshTerminalRunsPlainCodexAndMissingWorkspaceNeverLaunchesIt() {
        installCodex()
        val missing = File(temp.root, "missing")
        assertEquals(72, status(start(codexCommand("legacy", missing.path, null))))
        assertFalse(calls.exists())
        assertEquals(0, status(start(codexCommand("legacy", temp.root.path, null))))
        assertEquals(listOf("call", temp.root.path), calls.readLines())
        assertTrue(codexCommand(chat, null, null).contains("cd -- '/root'"))
    }

    @Test fun unavailableGuestBinaryOrLockDirectoryDoesNotStartASession() {
        val missing = start(codexCommand(chat, temp.root.path, null), extraEnv = mapOf("PATH" to bin.path))
        assertEquals(127, status(missing))
        installCodex()
        File(temp.root, "locks").writeText("occupied")
        val unusable = start(codexCommand(chat, temp.root.path, null))
        assertEquals(73, status(unusable))
        assertFalse(calls.exists())
    }

    @Test fun invalidPersistenceCannotFallBackToANewThreadOrEscapeItsChatLock() {
        for (invalid in listOf("", "latest", "--last", thread.uppercase(), "$thread ", "../$thread", "$thread\n")) {
            assertThrows(IllegalArgumentException::class.java) { codexCommand(chat, "/root", invalid) }
            assertThrows(IllegalArgumentException::class.java) { codexCommand(invalid, "/root", null) }
        }
        assertThrows(IllegalArgumentException::class.java) { codexCommand(chat, "relative", thread) }
    }

    @Test fun appServerAndTerminalLockTheSameChatAndPermitIndependentChats() {
        installCodex()
        val terminal = codexCommand(chat, temp.root.path, thread)
        val server = etaLockedCodexCommand(chat, temp.root.path, listOf("codex", "app-server"))
        for ((first, second) in listOf(server to terminal, terminal to server)) {
            ready.delete()
            val holding = start(first, hold = true)
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!ready.exists() && holding.isAlive && System.nanoTime() < deadline) Thread.sleep(10)
                assertTrue("First Codex process did not take its lock", ready.exists())
                assertEquals(75, status(start(second)))
                assertEquals(0, status(start(codexCommand("legacy", temp.root.path, null))))
            } finally {
                holding.outputStream.close()
                status(holding)
            }
            assertEquals(0, status(start(second)))
        }
    }
}
