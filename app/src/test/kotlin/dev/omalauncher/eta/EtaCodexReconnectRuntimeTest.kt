package dev.omalauncher.eta

import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaCodexReconnectRuntimeTest {
    private val chat = UUID.randomUUID().toString()
    private val thread = UUID.randomUUID().toString()
    private val client = UUID.randomUUID().toString()

    private inner class Probe(val scenario: String) {
        val log = Files.createTempFile("eta-codex-reconnect", ".jsonl")
        val calls get() = Files.readAllLines(log).map(::JSONObject)
        val starts get() = calls.filter { it.optString("method") == "turn/start" }.map { it.getJSONObject("params") }
        val events = mutableListOf<EtaLocalCodexEvent>()
        val accepted = mutableListOf<EtaCodexReadback>()
        val prepared = mutableListOf<EtaCodexReadback>()
        val signals = mutableListOf<EtaNetworkRecovery>()
        var enabled = true
        var allowed = true
        var waiting: suspend (Long) -> Boolean = { true }

        suspend fun runTurn(): String {
            val runtime = EtaLocalCodexRuntime({ true }, {
                ProcessBuilder("python3", "-u", "-c", server, scenario, thread, log.toString()).start()
            }, { it.destroyForcibly() }, 8_000, 8_000)
            val policy = EtaCodexReconnect(
                continuity = EtaContinuity({ enabled }, waiting),
                signal = { signals += it },
                prepare = { prepared += it; allowed },
            )
            return runtime.run(chat, null, "/root", "Test", "unique-request",
                listOf(EtaAttachment.Text("notes.txt", "unique-attachment")), launcherContext = "unique-context",
                clientUserMessageId = client, onEvent = { events += it }, onAccepted = { accepted += it },
                approve = { error("Unexpected approval") }, reconnect = policy)
        }

        suspend fun expectPause(expectedStarts: Int = 1) {
            val failure = runCatching { runTurn() }.exceptionOrNull()
            assertTrue("$scenario: $failure", failure is EtaLocalCodexFailure)
            assertEquals(scenario, "turn_failed", (failure as EtaLocalCodexFailure).reason)
            assertEquals(scenario, expectedStarts, starts.size)
            assertEquals(scenario, 1, events.count { it is EtaLocalCodexEvent.Failed })
            assertTrue(scenario, events.none { it is EtaLocalCodexEvent.Done })
        }
    }

    private suspend fun probe(scenario: String, test: suspend Probe.() -> Unit) {
        val probe = Probe(scenario)
        try {
            withTimeout(12_000) { probe.test() }
        } finally {
            Files.deleteIfExists(probe.log)
        }
    }

    @Test fun nineStreamDisconnectsContinueOnlyWithANewReceiptInTheSameProcessAndThread() = runBlocking {
        probe("recover") {
            assertEquals("done", runTurn())
            assertEquals(1, calls.count { it.optString("method") == "initialize" })
            assertEquals(1, calls.count { it.optString("method") == "thread/start" })
            assertTrue(calls.none { it.optString("method") == "thread/resume" })
            assertTrue(calls.any { it.optString("method") == "thread/turns/list" })
            assertEquals(listOf(thread, thread), starts.map { it.getString("threadId") })
            val next = starts.last().getString("clientUserMessageId")
            assertEquals(client, starts.first().getString("clientUserMessageId"))
            assertNotEquals(client, next)
            assertEquals(EtaCodexReadback(thread, "", next), prepared.single())
            assertTrue(prepared.single().valid)
            assertEquals(listOf(EtaCodexReadback(thread, "t1", client), EtaCodexReadback(thread, "t2", next)), accepted)
            val followUp = starts.last().getJSONArray("input")
            assertEquals(1, followUp.length())
            assertTrue(followUp.getJSONObject(0).getString("text").isNotBlank())
            for (marker in listOf("unique-request", "unique-attachment", "unique-context")) {
                assertTrue(starts.first().toString().contains(marker))
                assertFalse(starts.last().toString().contains(marker))
            }
            assertTrue(EtaNetworkRecovery.Waiting in signals)
            assertEquals(1, signals.count { it == EtaNetworkRecovery.Resuming })
            assertEquals(1, events.count { it is EtaLocalCodexEvent.Ready })
            assertTrue(events.none { it is EtaLocalCodexEvent.Failed })
            assertEquals(1, events.count { it is EtaLocalCodexEvent.Done })
        }
    }

    @Test fun partialOutputOrToolActivityBlocksContinuationEvenIfHistoryLostThoseEvents() = runBlocking {
        for (scenario in listOf("partial", "command", "dynamic", "unknown", "changedItem", "terminalTool", "ackTool", "activeTool")) {
            probe(scenario) { expectPause() }
        }
    }

    @Test fun onlyAnUnambiguousFailedTurnWithTheExactUserMessageCanContinue() = runBlocking {
        for (scenario in listOf("unsupported", "summary", "otherTurn", "otherClient", "otherItem", "otherRoot",
            "running", "storedTool", "rejected")) {
            probe(scenario) { expectPause() }
        }
    }

    @Test fun switchingOffUnlimitedOrRevokingConsentDuringRecoveryPreventsDispatch() = runBlocking {
        probe("disabled") { enabled = false; expectPause() }
        probe("switchedOff") { waiting = { enabled = false; false }; expectPause() }
        probe("revoked") {
            allowed = false
            expectPause()
            assertEquals(1, prepared.size)
        }
    }

    @Test fun aSecondExhaustedTurnCannotCascadeIntoMoreRequests() = runBlocking {
        probe("twice") {
            expectPause(expectedStarts = 2)
            assertEquals(1, prepared.size)
        }
    }

    @Test fun cancellingWhileOfflineLeavesExactlyOneDispatch() = runBlocking {
        probe("offline") {
            val offline = CompletableDeferred<Unit>()
            waiting = { offline.complete(Unit); awaitCancellation() }
            val job = launch { runTurn() }
            offline.await()
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(1, starts.size)
            assertTrue(prepared.isEmpty())
        }
    }

    private val server = """
        import json, sys
        scenario, thread, path = sys.argv[1:]
        def emit(**message):
            print(json.dumps(message))
        def ack(**result):
            emit(id=req['id'], result=result)
        def event(method, **params):
            emit(method=method, params=dict(threadId=thread, **params))
        n = 0
        for line in sys.stdin:
            with open(path, 'a') as log:
                log.write(line)
            req = json.loads(line)
            method = req.get('method')
            if method == 'initialize':
                ack(userAgent='codex_cli_rs/0.172.0-alpha.2 (Linux; arm64)')
            elif method == 'thread/start':
                ack(thread={'id':thread})
            elif method == 'turn/start':
                n += 1
                tid = 't'+str(n)
                params = req['params']
                turn = dict(id=tid, rootTurnId=tid, items=[], itemsView='notLoaded', status='inProgress', error=None)
                conflict = dict(turn, items=[dict(type='commandExecution', id='command')])
                ack(turn=conflict if scenario == 'ackTool' else turn)
                event('turn/started', turn=conflict if scenario == 'activeTool' else turn)
                user = dict(type='userMessage', id='u'+str(n), clientId=params['clientUserMessageId'], content=params['input'])
                event('item/started', turnId=tid, item=dict(user, id='other') if scenario == 'changedItem' else user)
                event('item/completed', turnId=tid, item=user)
                if n > 1 and (scenario != 'twice' or n > 2):
                    answer = dict(type='agentMessage', id='reply', phase='final_answer', text='done')
                    event('item/completed', turnId=tid, item=answer)
                    event('turn/completed', turn=dict(turn, status='completed'))
                    continue
                if scenario == 'partial':
                    event('item/agentMessage/delta', turnId=tid, itemId='answer', delta='partial')
                if scenario in ('command','dynamic','unknown'):
                    kind = dict(command='commandExecution', dynamic='dynamicToolCall', unknown='futureItem')[scenario]
                    event('item/completed', turnId=tid, item=dict(id='effect', type=kind, status='completed'))
                reason = 'stream disconnected before completion: stream closed before response.completed'
                for i in range(9):
                    info = {'responseStreamDisconnected':{'httpStatusCode':None}}
                    event('error', turnId=tid, willRetry=True, error=dict(codexErrorInfo=info, message='Reconnecting...', additionalDetails=reason))
                error = dict(codexErrorInfo='other', message=reason)
                if scenario == 'rejected':
                    error = dict(codexErrorInfo='unauthorized', message='Sign in again')
                event('error', turnId=tid, willRetry=False, error=error)
                turn.update(status='failed', error=error, completedAt=1797823652)
                terminal = dict(turn, items=[dict(type='fileChange', id='op')], itemsView='full') if scenario == 'terminalTool' else turn
                event('turn/completed', turn=terminal)
            elif method == 'thread/turns/list':
                assert req['params'] == dict(threadId=thread, sortDirection='desc', limit=1, itemsView='full')
                if scenario == 'unsupported':
                    emit(id=req['id'], error={'code':-32601})
                    continue
                row = dict(turn, itemsView='full', items=[dict(user)])
                if scenario == 'summary': row['itemsView']='summary'
                if scenario == 'otherTurn': row['id']='other'
                if scenario == 'otherClient': row['items'][0]['clientId']='other'
                if scenario == 'otherItem': row['items'][0]['id']='other'
                if scenario == 'otherRoot': row['rootTurnId']='other'
                if scenario == 'running': row['status']='inProgress'
                if scenario == 'storedTool': row['items'].append(dict(type='commandExecution', id='effect'))
                ack(data=[row])
    """.trimIndent()
}
