package dev.omalauncher.androidwindow

import android.content.Context
import android.os.IBinder

internal class WindowConnection(context: Context) {
    val supported = false

    fun connect(
        method: AndroidMethod,
        onReady: (AndroidMethod, IBinder) -> Unit,
        onFailure: (String) -> Unit,
        recovery: Boolean = false,
    ) {
        onFailure("UNSUPPORTED")
    }

    fun disconnect() = Unit
}
