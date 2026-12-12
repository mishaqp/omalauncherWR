package dev.omalauncher.system

import android.content.Context
import androidx.compose.runtime.Composable

internal object SystemIntegration {
    val available = false
    fun install(context: Context) = Unit

    @Composable
    fun Panel(onDismiss: () -> Unit, onGestures: () -> Unit) = Unit
}

internal object SystemActions {
    fun windowsEnabled(context: Context) = false
    fun stopEnabled(context: Context) = false
    suspend fun stop(context: Context, packageName: String) = false
}
