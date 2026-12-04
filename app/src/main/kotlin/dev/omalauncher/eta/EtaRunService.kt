package dev.omalauncher.eta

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

class EtaRunService : Service() {
    private var lastStart = 0
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun getResources(): Resources = application?.resources ?: super.getResources()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val id = intent?.identifier
        if (!promoted) {
            try {
                ensureChannel(this)
                val notice = activeNotification(this, runs.latest)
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
            current = this
        }
        if (id != null) {
            when (intent.action) {
                START -> runs.delivered(id)
                STOP -> runs.stop(id)
            }
        }
        refresh()
        return START_NOT_STICKY
    }

    private fun promotionFailed(intent: Intent?, id: String?) {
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
        if (runs.canStop) {
            if (stopSelfResult(lastStart)) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                promoted = false
            }
        } else {
            post(this, null, ACTIVE_ID, activeNotification(this, runs.latest))
        }
    }

    override fun onDestroy() {
        if (current === this) {
            current = null
            runs.stopDelivered()
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "eta_runs"
        private const val ACTIVE_ID = 0x455441
        private const val RESULT_ID = 1
        private const val START = "dev.omalauncher.eta.RUN"
        private const val STOP = "dev.omalauncher.eta.STOP_RUN"

        private val runs = EtaRunRegistry()
        private var current: EtaRunService? = null

        @MainThread
        internal fun start(context: Context, entry: EtaLaunchContext, conversationId: String, onStop: (EtaRunStopCause) -> Unit): EtaRunLease? {
            checkMainThread()
            val app = context.applicationContext
            val id = UUID.randomUUID().toString()
            val acknowledged = runs.begin(id, entry, conversationId, onStop)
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
            return EtaRunLease(acknowledged) { outcome ->
                checkMainThread()
                val run = runs.finish(id) ?: return@EtaRunLease
                try {
                    ensureChannel(app)
                    val title = when (outcome) {
                        EtaRunOutcome.Completed -> R.string.eta_run_completed
                        EtaRunOutcome.Failed -> R.string.eta_run_failed
                        EtaRunOutcome.Stopped -> R.string.eta_run_stopped
                        EtaRunOutcome.Paused -> R.string.eta_run_paused
                    }
                    val result = notification(app, title).setContentIntent(open(app, run)).setAutoCancel(true).build()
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

        private fun activeNotification(context: Context, run: EtaRunRegistry.Run?): Notification {
            val builder = notification(context, R.string.eta_run_active).setOngoing(true)
            if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            if (run != null) {
                builder.setContentIntent(open(context, run))
                if (run.onStop != null) {
                    val intent = Intent(context, EtaRunService::class.java).setAction(STOP).setIdentifier(run.id)
                    val stop = PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                    builder.addAction(Notification.Action.Builder(null, context.getString(R.string.eta_run_stop), stop).build())
                }
            }
            return builder.build()
        }

        private fun open(context: Context, run: EtaRunRegistry.Run): PendingIntent {
            val intent = EtaChatActivity.intent(context, run.entry, run.conversationId).setIdentifier(run.id)
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }

        private fun post(context: Context, tag: String?, id: Int, notification: Notification) {
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val manager = context.getSystemService(NotificationManager::class.java)
            try {
                if (manager.areNotificationsEnabled()) manager.notify(tag, id, notification)
            } catch (_: SecurityException) {
                return
            }
        }
    }
}
