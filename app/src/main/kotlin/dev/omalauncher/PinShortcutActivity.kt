package dev.omalauncher

import android.content.pm.LauncherApps
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.omalauncher.ui.KeyIndicated
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.home.PinShortcutDialog
import dev.omalauncher.apps.shortcutLabel
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.widgets.tilePageNear

/**
 * Android leaves asking before ShortcutManager.requestPinShortcut to the default home app, and apps only offer
 * shortcuts when it can: without this, browsers don't install websites at all.
 */
class PinShortcutActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A plain Application while a backup or device transfer runs: no runtime to add the shortcut to.
        if (application !is App) {
            finish()
            return
        }
        val request =
            getSystemService(LauncherApps::class.java)
                .getPinItemRequest(intent)
                ?.takeIf { it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT && it.isValid }
        val info = request?.shortcutInfo
        if (request == null || info == null) {
            finish()
            return
        }
        val catalog = runtime.androidApps
        setContent {
            KeyIndicated {
                LauncherDirection {
                    PinShortcutDialog(
                        label = shortcutLabel(info),
                        from = catalog.apps.firstOrNull { it.component.packageName == info.`package` && it.user == info.userHandle }?.label,
                        loadIcon = { catalog.iconOf(info) },
                        onAdd = {
                            catalog.accept(request)?.let {
                                val engine = runtime.widgets
                                engine.shortcuts.addAndroidShortcut(it, engine.tilePageNear(engine.activePage, 1 to 1))
                            }
                            finish()
                        },
                        onDismiss = ::finish,
                    )
                }
            }
        }
    }
}
