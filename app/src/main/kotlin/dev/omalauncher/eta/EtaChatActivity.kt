package dev.omalauncher.eta

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.omalauncher.InstantActivity

class EtaChatActivity : InstantActivity() {
    private lateinit var model: EtaChatModel

    override fun create(savedInstanceState: Bundle?) {
        val target = intent.getStringExtra(EXTRA_TARGET)
        runtime.start()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                EtaChatModel(applicationContext, runtime, target) as T
        }
        model = ViewModelProvider(this, factory)[EtaChatModel::class.java]
        setInstantContent {
            BackHandler { closeChat() }
            EtaChatScreen(model, target, onClose = ::closeChat)
        }
    }

    private fun closeChat() {
        model.cancel()
        finish()
    }

    companion object {
        const val EXTRA_TARGET = "eta_target"
    }
}
