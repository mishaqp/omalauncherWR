package dev.omalauncher.eta

import android.content.Context
import androidx.annotation.MainThread
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import dev.omalauncher.Runtime

@MainThread
internal object EtaChatSessions {
    private class Slot(override val viewModelStore: ViewModelStore, val model: EtaChatModel) : ViewModelStoreOwner

    private val sessions = EtaSessionPool<String?, Slot>(12, { it.model.canEvict }, { it.viewModelStore.clear() })

    fun open(context: Context, runtime: Runtime, entry: EtaLaunchContext): EtaChatModel = sessions.get(entry.target) {
        val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                EtaChatModel(context.applicationContext, runtime, entry) as T
        }
        Slot(owner.viewModelStore, ViewModelProvider(owner, factory)[EtaChatModel::class.java])
    }.model
}
