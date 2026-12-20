package dev.omalauncher.eta

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.Signal
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.annotation.MainThread
import dev.omalauncher.R
import java.util.UUID

internal fun EtaCompletionProof.summary(context: Context) = buildList {
    if (uncertain) add(context.getString(R.string.eta_recovery_review))
    if (conflicts > 0) add(context.getString(R.string.eta_files_changed, conflicts))
    if (matched > 0) add(context.getString(R.string.eta_files_verified, matched))
    if (unverified > 0) add(context.getString(R.string.eta_files_unverified, unverified))
}.joinToString("  •  ")

class EtaRunService : Service() {
    private var lastStart = 0
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun getResources(): Resources = application?.resources ?: super.getResources()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LauncherDiagnostics.event(Area.Service, Signal.Request)
        lastStart = startId
        val id = intent?.identifier
        if (!promoted) {
            try {
                ensureChannel(this)
                val notice = activeNotification(this)
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(ACTIVE_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(ACTIVE_ID, notice)
                }
            } catch (_: IllegalStateException) {
                promotionFailed(intent, id)
                return START_NOT_STICKY
            } catch (_: SecurityException) {
                promotionFailed(intent, id)
                return START_NOT_STICKY
            }
            promoted = true
            LauncherDiagnostics.event(Area.Service, Signal.Ready)
            current = this
        }
        if (id != null) {
            when (intent.action) {
                START -> runs.delivered(id)
                STOP -> runs.stop(id)
                CONTROL -> if (getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false) {
                    runs.act(id.substringBefore(':'), id.substringAfter(':', ""))
                }
            }
        }
        refresh()
        return START_NOT_STICKY
    }

    private fun promotionFailed(intent: Intent?, id: String?) {
        LauncherDiagnostics.event(Area.Service, Signal.Failure)
        if (id != null) {
            when (intent?.action) {
                START -> runs.promotionRefused(id)
                STOP -> runs.stop(id)
            }
        }
        stopSelfResult(lastStart)
    }

    private fun refresh() {
        if (!promoted) return
        val waiting = runs.waiting
        waitingNotifications.refresh(waiting, post = { run ->
            val notice = notification(this, R.string.eta_chat_status_wait)
                .setContentIntent(open(this, run)).setOngoing(true).build()
            post(this, waitingTag(run.id), WAITING_ID, notice)
        }, cancel = ::cancelWaitingNotification)
        if (runs.canStop) {
            if (stopSelfResult(lastStart)) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                promoted = false
            }
        } else {
            post(this, null, ACTIVE_ID, activeNotification(this, waiting))
        }
    }

    private fun cancelWaitingNotification(id: String) {
        getSystemService(NotificationManager::class.java).cancel(waitingTag(id), WAITING_ID)
    }

    override fun onDestroy() {
        LauncherDiagnostics.event(Area.Service, Signal.Destroy)
        if (current === this) {
            current = null
            waitingNotifications.clear(::cancelWaitingNotification)
            runs.stopDelivered()
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "eta_runs"
        private const val ACTIVE_ID = 0x455441
        private const val RESULT_ID = 1
        private const val WAITING_ID = 2
        private const val START = "dev.omalauncher.eta.RUN"
        private const val CONTROL = "dev.omalauncher.eta.CONTROL_RUN"
        private const val STOP = "dev.omalauncher.eta.STOP_RUN"

        private val runs = EtaRunRegistry()
        private val waitingNotifications = EtaWaitingNotifications()
        private var current: EtaRunService? = null

        @MainThread
        internal fun start(
            context: Context, entry: EtaLaunchContext, conversationId: String, workshop: Boolean = false,
            proof: () -> EtaCompletionProof? = { null }, onStop: (EtaRunStopCause) -> Unit,
        ): EtaRunLease? {
            checkMainThread()
            val app = context.applicationContext
            val id = UUID.randomUUID().toString()
            val acknowledged = runs.begin(id, entry, conversationId, workshop, onStop)
            val intent = Intent(app, EtaRunService::class.java).setAction(START).setIdentifier(id)
            val started = try {
                app.startForegroundService(intent) != null
            } catch (_: IllegalStateException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (!started) {
                runs.reject(id)
                return null
            }
            return EtaRunLease(acknowledged, updateWaiting = { waiting ->
                checkMainThread()
                if (runs.setWaitingForUser(id, waiting)) current?.refresh()
            }, updateQueue = { queued ->
                checkMainThread()
                if (runs.setQueued(id, queued)) current?.refresh()
            }, updateControl = { phase, manual, action ->
                checkMainThread()
                if (runs.setControl(id, phase, manual, action)) current?.refresh()
            }) { outcome ->
                checkMainThread()
                val run = runs.finish(id) ?: return@EtaRunLease
                try {
                    ensureChannel(app)
                    val title = when (outcome) {
                        EtaRunOutcome.Completed -> R.string.eta_run_completed
                        EtaRunOutcome.Failed -> R.string.eta_run_failed
                        EtaRunOutcome.Stopped -> R.string.eta_run_stopped
                        EtaRunOutcome.Paused -> R.string.eta_run_paused
                        EtaRunOutcome.NeedsInput -> R.string.eta_chat_status_wait
                    }
                    val result = notification(app, title).apply {
                        if (run.workshop) setContentText(app.getString(R.string.eta_workshop_title))
                        else proof()?.let { setContentText(it.summary(app)) }
                    }.setContentIntent(open(app, run)).setAutoCancel(true).build()
                    post(app, "eta_result_" + run.id, RESULT_ID, result)
                } catch (_: SecurityException) {
                    return@EtaRunLease
                } finally {
                    current?.refresh()
                }
            }
        }

        private fun checkMainThread() {
            check(Looper.myLooper() == Looper.getMainLooper()) { "Manage Eta runs on the main thread." }
        }

        private fun ensureChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.eta_run_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }

        private fun notification(context: Context, title: Int): Notification.Builder =
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(title))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOnlyAlertOnce(true)

        private fun activeNotification(context: Context, waiting: List<EtaRunRegistry.Run> = runs.waiting): Notification {
            val run = runs.foreground
            val title = when {
                run in waiting -> R.string.eta_chat_status_wait
                run?.queued == true -> R.string.eta_tasks_queued
                else -> run?.phase?.label() ?: R.string.eta_run_active
            }
            val builder = notification(context, title).setOngoing(true)
            if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            if (run != null) {
                if (run.workshop) builder.setContentText(context.getString(R.string.eta_workshop_title))
                builder.setContentIntent(open(context, run))
                if (run.onStop != null) {
                    run.actionId?.let { token ->
                        val label = when {
                            run.phase != EtaControlPhase.Active -> R.string.eta_control_resume
                            run.manual -> R.string.eta_control_take
                            else -> R.string.eta_control_pause
                        }
                        val signal = Intent(context, EtaRunService::class.java).setAction(CONTROL).setIdentifier(run.id + ":" + token)
                        val action = PendingIntent.getForegroundService(context, 0, signal, PendingIntent.FLAG_IMMUTABLE)
                        builder.addAction(Notification.Action.Builder(null, context.getString(label), action).build())
                    }
                    val intent = Intent(context, EtaRunService::class.java).setAction(STOP).setIdentifier(run.id)
                    val stop = PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                    builder.addAction(Notification.Action.Builder(null, context.getString(R.string.eta_run_stop), stop).build())
                }
            }
            return builder.build()
        }

        private fun open(context: Context, run: EtaRunRegistry.Run): PendingIntent {
            val intent = (if (run.workshop) EtaChatActivity.workshopIntent(context, run.conversationId)
                else EtaChatActivity.intent(context, run.entry, run.conversationId)).setIdentifier(run.id)
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }

        private fun waitingTag(id: String): String = "eta_waiting_" + id

        private fun post(context: Context, tag: String?, id: Int, notification: Notification): Boolean {
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            return try {
                if (!manager.areNotificationsEnabled()) return false
                manager.notify(tag, id, notification)
                true
            } catch (_: SecurityException) {
                false
            }
        }
    }
}
