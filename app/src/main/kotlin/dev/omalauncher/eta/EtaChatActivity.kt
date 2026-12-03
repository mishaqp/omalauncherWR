package dev.omalauncher.eta

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.omalauncher.InstantActivity
import dev.omalauncher.R

class EtaChatActivity : InstantActivity() {
    private lateinit var model: EtaChatModel

    override fun create(savedInstanceState: Bundle?) {
        val target = intent.getStringExtra(EXTRA_TARGET)
        val origin = EtaEntryOrigin.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ORIGIN) } ?: EtaEntryOrigin.Settings
        val page = if (intent.hasExtra(EXTRA_PAGE)) intent.getIntExtra(EXTRA_PAGE, 0) else null
        val entry = EtaLaunchContext(origin, target, intent.getStringExtra(EXTRA_SCREEN), page)
        runtime.start()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                EtaChatModel(applicationContext, runtime, entry) as T
        }
        model = ViewModelProvider(this, factory)[EtaChatModel::class.java]
        setInstantContent {
            BackHandler { closeChat() }
            EtaChatScreen(model, target, onClose = ::closeChat, onCodexLogin = { model.loginCodex(::openCodexBrowser) })
        }
    }

    private fun openCodexBrowser(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: android.content.ActivityNotFoundException) {
            model.cancel()
            Toast.makeText(this, R.string.eta_chat_run_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun closeChat() {
        model.cancel()
        finish()
    }

    companion object {
        const val EXTRA_TARGET = "eta_target"
        const val EXTRA_ORIGIN = "eta_origin"
        const val EXTRA_SCREEN = "eta_screen"
        const val EXTRA_PAGE = "eta_page"
    }
}
