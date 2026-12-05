package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import dev.omalauncher.InstantActivity
import dev.omalauncher.R

class EtaChatActivity : InstantActivity() {
    private data class Surface(
        val model: EtaChatModel,
        val entry: EtaLaunchContext,
        val requestedConversationId: String?,
        val generation: Long,
    )

    private var surface by mutableStateOf<Surface?>(null)
    private var generation = 0L
    private var started = false
    private val appearancePrefs by lazy { getSharedPreferences("eta-chat-appearance", Context.MODE_PRIVATE) }
    private var appearance by mutableStateOf(EtaChatAppearance())

    override fun create(savedInstanceState: Bundle?) {
        runtime.start()
        attach(savedInstanceState?.takeIf { it.containsKey(EXTRA_ORIGIN) } ?: intent.extras)
        if (isTaskRoot) describeTask(getString(R.string.eta_chat_title), null)
        val savedTheme = appearancePrefs.getString("theme", null)
        appearance = EtaChatAppearance(EtaChatTheme.entries.firstOrNull { it.name == savedTheme } ?: EtaChatTheme.Light,
            appearancePrefs.getBoolean("monochrome", false))
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        setInstantContent(lightBars = !appearance.dark(systemDark), lightOverride = { !appearance.dark(isSystemInDarkTheme()) }) {
            val current = surface ?: return@setInstantContent
            val focus = LocalFocusManager.current
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(current.generation) {
                focus.clearFocus(force = true)
                keyboard?.hide()
            }
            val close = {
                focus.clearFocus(force = true)
                keyboard?.hide()
                closeChat(current.model)
            }
            BackHandler(onBack = close)
            key(current.generation) {
                EtaChatColors(appearance.dark(isSystemInDarkTheme()), appearance.monochrome) {
                    EtaChatScreen(
                        current.model, appearance, onAppearance = { selection ->
                            appearance = selection
                            appearancePrefs.edit().putString("theme", selection.theme.name).putBoolean("monochrome", selection.monochrome).apply()
                        }, onClose = close,
                        onCodexLogin = { current.model.loginCodex { uri -> openCodexBrowser(current.model, uri) } },
                        onLiveCapture = { target, series ->
                            focus.clearFocus(force = true)
                            keyboard?.hide()
                            current.model.addLiveCapture(this@EtaChatActivity, target, series)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.hasExtra(EXTRA_ORIGIN) || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        setIntent(intent)
        attach(intent.extras)
    }

    override fun onStart() {
        super.onStart()
        started = true
        surface?.model?.setSurfaceVisible(true)
    }

    override fun onResume() {
        super.onResume()
        runtime.kwgt.noteCaptureOrigin(this)
    }

    override fun onStop() {
        started = false
        surface?.model?.setSurfaceVisible(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        surface?.let { current ->
            val id = current.model.conversationToRestore ?: current.requestedConversationId.takeIf { current.model.loading }
            outState.writeEntry(current.entry, id)
        }
        super.onSaveInstanceState(outState)
    }

    private fun attach(extras: Bundle?) {
        val entry = extras.readEntry()
        val conversationId = extras?.getString(EXTRA_CONVERSATION)
        val next = EtaChatSessions.open(applicationContext, runtime, entry)
        surface?.let { previous ->
            if (previous.model !== next) previous.model.setSurfaceVisible(false)
            if (previous.model !== next || previous.entry != entry ||
                (conversationId != null && conversationId != previous.model.activeConversationId)
            ) previous.model.closeSurface()
        }
        next.reopen(entry, conversationId)
        if (started) next.setSurfaceVisible(true)
        surface = Surface(next, entry, conversationId, ++generation)
    }

    private fun openCodexBrowser(model: EtaChatModel, uri: Uri) {
        if (isFinishing || isDestroyed || !started || surface?.model !== model) {
            model.cancelSignIn()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            model.cancelSignIn()
            Toast.makeText(this, R.string.eta_chat_run_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun closeChat(model: EtaChatModel) {
        if (surface?.model !== model) return
        model.setSurfaceVisible(false)
        model.closeSurface()
        if (!isTaskRoot || !moveTaskToBack(true)) finish()
    }

    companion object {
        private const val EXTRA_TARGET = "eta_target"
        private const val EXTRA_ORIGIN = "eta_origin"
        private const val EXTRA_SCREEN = "eta_screen"
        private const val EXTRA_PAGE = "eta_page"
        private const val EXTRA_CONVERSATION = "eta_conversation"

        @JvmStatic
        internal fun intent(context: Context, entry: EtaLaunchContext, conversationId: String? = null): Intent =
            Intent(context, EtaChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                putExtras(Bundle().apply { writeEntry(entry, conversationId) })
                if (conversationId != null) {
                    data = Uri.Builder().scheme("omalauncher-eta").authority("conversation").appendPath(conversationId).apply {
                        entry.target?.let { appendQueryParameter("target", it) }
                    }.build()
                }
            }

        private fun Bundle.writeEntry(entry: EtaLaunchContext, conversationId: String?) {
            putString(EXTRA_ORIGIN, entry.origin.name)
            putString(EXTRA_TARGET, entry.target)
            putString(EXTRA_SCREEN, entry.screen)
            entry.page?.let { putInt(EXTRA_PAGE, it) }
            putString(EXTRA_CONVERSATION, conversationId)
        }

        private fun Bundle?.readEntry(): EtaLaunchContext = EtaLaunchContext(
            EtaEntryOrigin.entries.firstOrNull { it.name == this?.getString(EXTRA_ORIGIN) } ?: EtaEntryOrigin.Settings,
            this?.getString(EXTRA_TARGET),
            this?.getString(EXTRA_SCREEN),
            this?.takeIf { it.containsKey(EXTRA_PAGE) }?.getInt(EXTRA_PAGE),
        )
    }
}
