package dev.omalauncher.eta

import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaCodexInputRuntimeTest {
    private val thread = UUID.randomUUID().toString()
    private val chat = UUID.randomUUID().toString()
    private val message = UUID.randomUUID().toString()

    private fun server(script: String): EtaLocalCodexRuntime =
        EtaLocalCodexRuntime({ true }, {
            ProcessBuilder("python3", "-u", "-c", """
                import json, sys
                thread, client = sys.argv[1:3]
                def emit(**message):
                    print(json.dumps(message))
                def ack(data):
                    emit(id=msg['id'], result=data)
                def ask(rpc, blocking):
                    q = {'id':'item', 'header':'Plan', 'question':'Step?'}
                    emit(id=rpc, method='item/tool/requestUserInput', params={'threadId':thread,
                        'turnId':'t', 'itemId':'question-'+str(rpc), 'isBlocking':blocking, 'questions':[q]})
                def answer():
                    return {'type':'agentMessage','id':'reply','phase':'final_answer','text':'done'}
                for line in sys.stdin:
                    msg = json.loads(line)
                    method = msg.get('method')
                    if method == 'initialize':
                        ack({'userAgent':'codex_cli_rs/0.179.0 (Linux; arm64)'})
                    elif method == 'thread/start':
                        ack({'thread':{'id':thread}})
                    elif method == 'initialized':
                        continue
                    else:
                        exec(sys.argv[3])
            """.trimIndent(), thread, message, script.trimIndent()).start()
        }, { it.destroyForcibly() }, 12_000, 10_000)

    @Test fun optionalPromptDoesNotBlockMandatoryPromptAndEachWritesOnlyOneReply() = runBlocking {
        val runtime = server("""
            if method == 'turn/start':
                assert msg['params']['clientUserMessageId'] == client
                ack({'turn':{'id':'t'}})
                ask(10, False)
                ask('10', True)
                replies = []
            else:
                reply = msg['result']['answers']['item']['answers']
                replies.append((msg['id'],reply))
                if len(replies) == 2:
                    assert replies == [('10',['required']),(10,['optional'])]
                    emit(method='item/completed',params={'threadId':thread,'turnId':'t','item':answer()})
                    emit(method='turn/completed',params={'threadId':thread,'turn':{'id':'t','status':'completed'}})
        """)
        val responses = mutableListOf<String>()
        var answeredRequired = false
        val reply = withTimeout(15_000) {
            runtime.run(chat, null, "/root", "Help", "Go", emptyList(), clientUserMessageId = message,
                onEvent = { if (it is EtaLocalCodexEvent.QuestionAnswered) responses += it.answers.getValue(0) },
                ask = { item ->
                    if (!item.blocking && !answeredRequired) awaitCancellation()
                    if (item.blocking) answeredRequired = true
                    mapOf(0 to if (item.blocking) "required" else "optional")
                }, approve = { error("Input cannot become a permission decision") })
        }
        assertEquals("done", reply)
        assertEquals(listOf("required", "optional"), responses)
    }

    @Test fun lostStartReplyRecoversOnlyFromTheSubmittedMessageAndNeverRunsItAgain() = runBlocking {
        val file = Files.createTempFile("eta-requests", ".txt")
        try {
            val runtime = server("""
                if method == 'turn/start':
                    assert msg['params']['clientUserMessageId'] == client
                    with open('$file', 'a') as f: print('start', file=f)
                    sys.exit(0)
                elif method == 'thread/turns/list':
                    assert msg['params']['threadId'] == thread
                    with open('$file', 'a') as f: print('read', file=f)
                    ack({'data':[{'id':'t','status':'completed','itemsView':'full',
                        'items':[{'type':'userMessage','clientId':client},answer()]}]})
            """)
            val reply = withTimeout(15_000) {
                runtime.run(chat, null, "/root", "Help", "Go", emptyList(), clientUserMessageId = message,
                    onEvent = {}, approve = { false })
            }
            assertEquals("done", reply)
            assertEquals(listOf("start", "read"), Files.readAllLines(file))
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
