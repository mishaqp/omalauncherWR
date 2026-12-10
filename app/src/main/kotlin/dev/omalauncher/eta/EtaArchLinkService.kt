package dev.omalauncher.eta

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import dev.omalauncher.App
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class EtaArchLinkService : Service() {
    private data class OptionsQuery(val owner: IBinder, val id: String, val job: Job)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runtime get() = (application as App).runtime
    private val console by lazy { EtaLocalCodexRuntime(runtime) }
    private val optionsQueries = mutableMapOf<EtaConsoleAgent, OptionsQuery>()
    private val optionsLocks = EtaConsoleAgent.entries.associateWith { Mutex() }
    private val runs = EtaArchRuns(scope, { runtime.linuxRunning }) { request, delta ->
        console.run(request.id, null, null, "Reply to the user directly without using tools or running commands.",
            request.prompt, request.attachments, onEvent = { if (it is EtaLocalCodexEvent.Text) delta(it.delta) },
            approve = { false }, agent = request.agent, settings = request.settings, workshopOnly = true)
    }
    private val incoming = Messenger(Handler(Looper.getMainLooper()) { message -> receive(message); true })

    override fun onBind(intent: Intent?): IBinder = incoming.binder

    override fun onUnbind(intent: Intent?): Boolean {
        runs.close()
        closeOptions()
        return false
    }

    override fun onDestroy() {
        runs.close()
        closeOptions()
        scope.cancel()
        super.onDestroy()
    }

    private fun receive(message: Message) {
        val uid = message.sendingUid
        if (uid < 0 ||
            packageManager.getPackagesForUid(uid)?.contains(EtaArchLink.CLIENT) != true ||
            packageManager.checkPermission(EtaArchLink.PERMISSION, EtaArchLink.CLIENT) != PackageManager.PERMISSION_GRANTED
        ) return
        val reply = message.replyTo ?: return
        val data = message.data
        val id = data.getString(EtaArchLink.ID).orEmpty().take(36)
        if (data.getInt(EtaArchLink.VERSION_KEY) != EtaArchLink.VERSION) {
            push(reply, EtaArchLink.FAILED, id, "protocol_version")
            return
        }
        when (message.what) {
            EtaArchLink.HELLO -> {
                runtime.start()
                push(reply, EtaArchLink.READY, arch = runtime.linuxRunning)
            }
            EtaArchLink.OPTIONS -> {
                val optionsId = data.getString(EtaArchLink.ID)
                val agent = etaArchAgent(data.getString(EtaArchLink.AGENT))
                if (optionsId != null && etaLocalCodexThreadIdValid(optionsId) && agent != null) options(reply, optionsId, agent)
                else push(reply, EtaArchLink.FAILED, id, "invalid_request")
            }
            EtaArchLink.SEND -> {
                val imageName = data.getString(EtaArchLink.IMAGE_NAME)
                val jpeg = data.getByteArray(EtaArchLink.IMAGE_JPEG)
                val textName = data.getString(EtaArchLink.TEXT_NAME)
                val textFile = data.getString(EtaArchLink.TEXT_FILE)
                val fields = listOf(EtaArchLink.IMAGE_NAME to imageName, EtaArchLink.IMAGE_JPEG to jpeg,
                    EtaArchLink.TEXT_NAME to textName, EtaArchLink.TEXT_FILE to textFile)
                if (fields.any { (key, value) -> value == null && data.containsKey(key) }) {
                    push(reply, EtaArchLink.FAILED, id, "attachment_invalid")
                    return
                }
                val reasoning = data.getString(EtaArchLink.REASONING)
                if (data.containsKey(EtaArchLink.REASONING) && (reasoning == null || !etaConsoleOptionIdValid(reasoning))) {
                    push(reply, EtaArchLink.FAILED, id, "options_unavailable")
                    return
                }
                val request = etaArchRequest(data.getString(EtaArchLink.ID), data.getString(EtaArchLink.AGENT), data.getString(EtaArchLink.CONTENT),
                    imageName, jpeg, textName, textFile, reasoning)
                if (request == null) {
                    push(reply, EtaArchLink.FAILED, id, if (fields.any { it.second != null }) "attachment_invalid" else "invalid_request")
                    return
                }
                runs.start(reply.binder, request) { event ->
                    val delivered = when (event) {
                        EtaArchEvent.Started -> push(reply, EtaArchLink.STARTED, id)
                        is EtaArchEvent.Text -> push(reply, EtaArchLink.TEXT, id, event.delta)
                        is EtaArchEvent.Done -> push(reply, EtaArchLink.DONE, id, event.answer)
                        is EtaArchEvent.Failed -> push(reply, EtaArchLink.FAILED, id, event.reason)
                        EtaArchEvent.Stopped -> push(reply, EtaArchLink.STOPPED, id)
                    }
                    if (!delivered) runs.stop(reply.binder, id)
                }
            }
            EtaArchLink.STOP -> if (!runs.stop(reply.binder, id) && !stopOptions(reply, id)) {
                push(reply, EtaArchLink.FAILED, id, "not_running")
            }
        }
    }

    private fun options(reply: Messenger, id: String, agent: EtaConsoleAgent) {
        if (!runtime.linuxRunning) {
            push(reply, EtaArchLink.FAILED, id, "arch_stopped")
            return
        }
        if (optionsQueries[agent]?.job?.isCancelled == false) {
            push(reply, EtaArchLink.FAILED, id, "busy")
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val levels = optionsLocks.getValue(agent).withLock {
                    console.options(null, agent, workshopOnly = true).etaArchReasoningLevels()
                }
                ensureActive()
                push(reply, EtaArchLink.OPTIONS_RESULT, id, levels = levels)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: EtaLocalCodexFailure) {
                push(reply, EtaArchLink.FAILED, id, failure.reason)
            } catch (_: Exception) {
                push(reply, EtaArchLink.FAILED, id, "options_unavailable")
            }
        }
        optionsQueries[agent] = OptionsQuery(reply.binder, id, job)
        job.invokeOnCompletion {
            scope.launch { if (optionsQueries[agent]?.job === job) optionsQueries.remove(agent) }
        }
        job.start()
    }

    private fun stopOptions(reply: Messenger, id: String): Boolean {
        val query = optionsQueries.values.firstOrNull { it.owner == reply.binder && it.id == id && it.job.isActive } ?: return false
        query.job.cancel()
        push(reply, EtaArchLink.STOPPED, id)
        return true
    }

    private fun closeOptions() {
        val active = optionsQueries.values.toList()
        optionsQueries.clear()
        active.forEach { it.job.cancel() }
    }

    private fun push(reply: Messenger, what: Int, id: String = "", content: String = "", arch: Boolean = false,
        levels: List<String>? = null,
    ): Boolean {
        val event = Message.obtain(null, what).apply {
            data = Bundle().apply {
                putInt(EtaArchLink.VERSION_KEY, EtaArchLink.VERSION)
                putString(EtaArchLink.ID, id)
                putString(EtaArchLink.CONTENT, content)
                putBoolean(EtaArchLink.ARCH, arch)
                if (what == EtaArchLink.READY) {
                    putBoolean(EtaArchLink.ATTACHMENTS, true)
                    putBoolean(EtaArchLink.REASONING_OPTIONS, true)
                }
                if (levels != null) putStringArrayList(EtaArchLink.REASONING_LEVELS, ArrayList(levels))
            }
        }
        return try {
            reply.send(event)
            true
        } catch (_: RemoteException) { false }
    }
}
