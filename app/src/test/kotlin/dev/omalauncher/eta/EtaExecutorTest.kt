package dev.omalauncher.eta

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaExecutorTest {
    private val config = EtaConfig("secret-token", "m", EtaProviderId.OPENAI)
    private val permit = EtaRootPermit(requireNotNull(config.rootOwner()))
    private fun args(cmd: String) = JSONObject().put("command", cmd)
    private fun shell(script: String): Process = ProcessBuilder("/bin/sh", "-c", script).start()
    private fun executor(start: (String, () -> Boolean) -> Process) =
        EtaExecutor({ true }, ::shell, { it.destroyForcibly() }, start)

    @Test fun changingModelKeepsGrantButAnotherProviderEndpointOrAccountCannotInheritIt() {
        assertEquals(permit.owner, config.copy(model = "other").rootOwner())
        assertNotEquals(permit.owner, config.copy(apiKey = "other").rootOwner())
        assertNotEquals(permit.owner, config.copy(provider = EtaProviderId.OPENROUTER).rootOwner())
        val custom = config.copy(provider = EtaProviderId.CUSTOM, baseUrl = "https://one.invalid")
        assertNotEquals(custom.rootOwner(), custom.copy(baseUrl = "https://two.invalid").rootOwner())
        assertNull(custom.copy(baseUrl = null).rootOwner())
        val codex = EtaCodexSession("account", "user", "access", "refresh", 5)
        val chat = config.copy(provider = EtaProviderId.CODEX, codex = codex)
        assertEquals(chat.rootOwner(), chat.copy(codex = codex.copy(accessToken = "new")).rootOwner())
        assertNotEquals(chat.rootOwner(), chat.copy(codex = codex.copy(subject = "other")).rootOwner())
        assertNull(chat.copy(codex = null).rootOwner())
        assertNull(chat.copy(codex = codex.copy(accountId = "", subject = "")).rootOwner())
    }

    @Test fun rootIsAnExplicitSettingAndRespectsToolRefusals() {
        val args = args("pwd")
        for (profile in EtaPrivacyProfile.entries) {
            val p = EtaPrivacyPolicy(profile)
            assertEquals(EtaPrivacyDecision.Deny, p.decision(ANDROID_ROOT_RUN, args))
            assertEquals(EtaPrivacyDecision.Confirm, p.decision("arch_run", args))
            for (name in listOf(ANDROID_ROOT_RUN, "arch_run", "arch_install_package", "arch_write_file")) {
                assertEquals(EtaPrivacyDecision.Allow, p.decision(name, args, fullRoot = true))
            }
            assertEquals(EtaPrivacyDecision.Confirm, p.decision(ANDROID_ACTION, args, fullRoot = true))
            assertEquals(EtaPrivacyDecision.Deny, p.decision(ANDROID_ROOT_RUN, args, "/root/.ssh", true))
        }
        for (name in listOf(ANDROID_ROOT_RUN, "arch_run", "arch_write_file", "arch_read_file")) {
            val p = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf(name))
            assertEquals(EtaPrivacyDecision.Deny, p.decision(ANDROID_ROOT_RUN, args, fullRoot = true))
        }
    }

    @Test fun ordinaryCallsStayUnprivilegedAndPrivilegedCallsUseTheConsoleBackend() = runBlocking {
        var roots = 0
        val exec = executor { script, ready ->
            check(ready())
            roots++
            shell(script)
        }
        val tools = EtaArchTools(exec)
        assertFalse(tools.specs.any { it.name == ANDROID_ROOT_RUN })
        assertTrue(tools.execute(ANDROID_ROOT_RUN, args("true")).isError)
        assertTrue(tools.execute("arch_run", args("true").put("root", true)).isError)
        assertFalse(tools.execute("arch_run", args("true")).isError)
        assertEquals(0, roots)
        val result = tools.executeRoot(args("read x || printf secret-token; printf err >&2"), permit, listOf(config))
        assertFalse(result.isError)
        val json = JSONObject(result.text)
        assertEquals(ANDROID_ROOT_RUN, json.getString("executor"))
        assertEquals("[redacted]", json.getString("stdout"))
        assertEquals("err", json.getString("stderr"))
        assertEquals(0, exec.consoleRoot("true").waitFor())
        assertEquals(2, roots)
        permit.revoke()
        assertTrue(tools.executeRoot(args("true"), permit, emptyList()).isError)
        assertEquals(2, roots)
    }

    @Test fun failedRootHandshakeCannotFallBackToGuestOrBeRetriedImplicitly() = runBlocking {
        var count = 0
        val tools = EtaArchTools(executor { _, _ -> count++; throw IOException("unavailable") })
        val result = tools.executeRoot(args("true"), permit, emptyList())
        assertTrue(result.outcomeUnknown && result.isError)
        assertEquals(1, count)
        val guard = EtaToolLoopGuard()
        guard.receipt("x", ANDROID_ROOT_RUN, JSONObject().put("code", "OUTCOME_UNKNOWN"))
        assertEquals("OUTCOME_UNKNOWN", guard.replayCode("y", ANDROID_ROOT_RUN))
        assertEquals("OUTCOME_UNKNOWN", guard.replayCode("z", "arch_run"))
    }

    @Test fun cancelAndRevocationStopTheActualProcess() = runBlocking {
        for (revoke in listOf(false, true)) {
            val started = CompletableDeferred<Process>()
            val tools = EtaArchTools(executor { script, _ -> shell(script).also { started.complete(it) } })
            val task = async { tools.executeRoot(args("exec sleep 30"), permit, emptyList()) }
            val process = withTimeout(5_000) { started.await() }
            if (revoke) {
                permit.revoke()
                val result = withTimeout(5_000) { task.await() }
                assertTrue(result.isError && result.outcomeUnknown)
            } else task.cancelAndJoin()
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
        }
    }
}
