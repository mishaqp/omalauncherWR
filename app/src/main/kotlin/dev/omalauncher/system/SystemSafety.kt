package dev.omalauncher.system

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

internal object SystemSafety {
    const val SAFE = "safe"
    private var current by mutableStateOf<Boolean?>(null)

    fun prefs(context: Context) = context.getSharedPreferences("oml_integration", Context.MODE_PRIVATE)

    fun disabled(context: Context) = current ?: prefs(context).getBoolean(SAFE, false)

    fun setDisabled(context: Context, disabled: Boolean) {
        current = disabled
        prefs(context).edit { putBoolean(SAFE, disabled) }
    }
}
