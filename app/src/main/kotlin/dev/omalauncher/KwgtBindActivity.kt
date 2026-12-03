package dev.omalauncher

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import dev.omalauncher.system.postNotification

class KwgtBindActivity : ComponentActivity() {
    private val kwgt get() = (application as App).runtime.kwgt
    private val token get() = intent.getStringExtra(TOKEN)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val consent = token?.let { kwgt.attachConsentScreen(it, this) } ?: return finish()
        @Suppress("DEPRECATION")
        if (savedInstanceState == null) runCatching { startActivityForResult(consent, BIND) }.onFailure { finish() }
    }

    @Deprecated("Closes the system consent by request code if the bridge times out")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != BIND) return
        token?.let { kwgt.consentResult(it, resultCode == RESULT_OK) }
        finish()
    }

    internal fun expire() {
        if (isFinishing || isDestroyed) return
        finishActivity(BIND)
        finish()
    }

    override fun onDestroy() {
        if (isFinishing) token?.let { kwgt.consentResult(it, false) }
        super.onDestroy()
    }

    companion object {
        private const val TOKEN = "kwgt-draft"
        private const val BIND = 1

        private fun notificationTag(token: String) = "kwgt-bind/$token"

        internal fun dismissNotification(context: Context, token: String) {
            context.getSystemService(NotificationManager::class.java).cancel(notificationTag(token), 0)
        }

        internal fun open(context: Context, token: String, remote: Boolean) {
            val intent = Intent(context, KwgtBindActivity::class.java).putExtra(TOKEN, token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            if (remote && context.postNotification(
                    "linux", context.getString(R.string.linux_notify_channel), context.getString(R.string.android_widgets_title),
                    context.getString(R.string.kwgt_bind_request), openIntent = intent, expiresIn = 70_000L, tag = notificationTag(token),
                )
            ) return
            context.startActivity(intent)
        }
    }
}
