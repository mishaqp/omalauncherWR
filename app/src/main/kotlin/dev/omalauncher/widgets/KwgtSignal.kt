package dev.omalauncher.widgets

import android.content.Context
import android.content.Intent
import dev.omalauncher.widgets.lang.KwgtSignalWords

internal class KwgtSignal private constructor(private val key: String, private val value: String) {
    val extras get() = mapOf(
        "org.kustom.action.EXT_NAME" to SOURCE,
        "org.kustom.action.VAR_NAME" to key,
        "org.kustom.action.VAR_VALUE" to value,
    )

    fun send(context: Context) {
        val intent = Intent("org.kustom.action.SEND_VAR").setPackage(KwgtWidgets.PACKAGE)
        for ((key, value) in extras) intent.putExtra(key, value)
        context.sendBroadcast(intent)
    }

    companion object {
        const val SOURCE = "omalauncher"

        fun of(key: String, value: String): KwgtSignal? =
            if (KwgtSignalWords.validName(key) && KwgtSignalWords.validValue(value)) KwgtSignal(key, value) else null
    }
}
