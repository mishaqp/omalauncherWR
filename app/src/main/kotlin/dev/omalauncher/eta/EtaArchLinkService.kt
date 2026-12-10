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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class EtaArchLinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runtime get() = (application as App).runtime
    private val console by lazy { EtaLocalCodexRuntime(runtime) }
    private val runs = EtaArchRuns(scope, { runtime.linuxRunning }) { request, delta ->
        console.run(request.id, null, null, "Reply to the user directly without using tools or running commands.",
            request.prompt, emptyList(), onEvent = { if (it is EtaLocalCodexEvent.Text) delta(it.delta) },
            approve = { false }, agent = request.agent, workshopOnly = true)
    }
    private val incoming = Messenger(Handler(Looper.getMainLooper()) { message -> receive(message); true })

    override fun onBind(intent: Intent?): IBinder = incoming.binder

    override fun onUnbind(intent: Intent?): Boolean {
        runs.close()
        return false
    }

    override fun onDestroy() {
        runs.close()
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
            EtaArchLink.SEND -> {
                val request = etaArchRequest(data.getString(EtaArchLink.ID), data.getString(EtaArchLink.AGENT), data.getString(EtaArchLink.CONTENT))
                if (request == null) {
                    push(reply, EtaArchLink.FAILED, id, "invalid_request")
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
            EtaArchLink.STOP -> if (!runs.stop(reply.binder, id)) {
                push(reply, EtaArchLink.FAILED, id, "not_running")
            }
        }
    }

    private fun push(reply: Messenger, what: Int, id: String = "", content: String = "", arch: Boolean = false): Boolean {
        val event = Message.obtain(null, what).apply {
            data = Bundle().apply {
                putInt(EtaArchLink.VERSION_KEY, EtaArchLink.VERSION)
                putString(EtaArchLink.ID, id)
                putString(EtaArchLink.CONTENT, content)
                putBoolean(EtaArchLink.ARCH, arch)
            }
        }
        return try {
            reply.send(event)
            true
        } catch (_: RemoteException) { false }
    }
}
