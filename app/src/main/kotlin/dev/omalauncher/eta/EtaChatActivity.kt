package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.InstantActivity
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class EtaChatActivity : InstantActivity() {
    private data class Surface(
        val model: EtaChatModel,
        val entry: EtaLaunchContext,
        val generation: Long,
        val barRequest: Boolean?,
    )

    private var surface by mutableStateOf<Surface?>(null)
    private var generation = 0L
    private val owner = Any()
    private var requestedScenario: String? = null
    private var started = false
    private var openJob: Job? = null
    private val appearancePrefs by lazy { etaAppearancePreferences() }
    private var appearance by mutableStateOf(EtaChatAppearance())
    private var workshopProject by mutableStateOf<String?>(null)
    private var workshopExit by mutableStateOf<(() -> Unit)?>(null)

    override fun create(savedInstanceState: Bundle?) {
        runtime.start()
        requestedScenario = intent.getStringExtra(EXTRA_SCENARIO).takeIf { savedInstanceState == null }
        workshopProject = savedInstanceState?.getString(EXTRA_WORKSHOP)
            ?: intent.getStringExtra(EXTRA_WORKSHOP).takeIf { savedInstanceState == null }
        attach(savedInstanceState?.takeIf { it.containsKey(EXTRA_ORIGIN) } ?: intent.extras)
        if (isTaskRoot) describeTask(getString(R.string.eta_chat_title), null)
        appearance = appearancePrefs.etaAppearance()
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        setInstantContent(lightBars = !appearance.dark(systemDark), lightOverride = { !appearance.dark(isSystemInDarkTheme()) }) {
            val current = surface ?: return@setInstantContent
            val focus = LocalFocusManager.current
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(current.generation) {
                focus.clearFocus(force = true)
                keyboard?.hide()
            }
            LaunchedEffect(current.generation, workshopProject == null) {
                current.model.setSurfaceVisible(started && workshopProject == null, owner)
            }
            val close = {
                focus.clearFocus(force = true)
                keyboard?.hide()
                closeChat(current.model)
            }
            if (Build.VERSION.SDK_INT < 34) BackHandler(onBack = close)
            EtaChatColors(appearance, isSystemInDarkTheme()) {
                EtaChatScreen(
                    current.model, appearance, onAppearance = { selection ->
                        appearance = selection
                        appearancePrefs.edit {
                            putString("theme", selection.theme.name)
                            putBoolean("monochrome", selection.monochrome)
                        }
                    }, onClose = close,
                    onSelectConversation = { id -> showChat(current.entry, id) },
                    onHistoryHit = { hit ->
                        if (!hit.historicalOnly) {
                            val entry = current.entry.takeIf { it.target == hit.target }
                                ?: EtaLaunchContext(if (hit.target == null) EtaEntryOrigin.Settings else EtaEntryOrigin.Widget,
                                    hit.target, null, null)
                            showChat(entry, hit.conversationId, hit = hit)
                        }
                    },
                    onNewConversation = { seed ->
                        if (surface === current && workshopProject == null && !isFinishing && !isDestroyed) {
                            showChat(current.entry, UUID.randomUUID().toString(), seed)
                        }
                    },
                    onCodexLogin = { current.model.loginCodex { uri -> openCodexBrowser(current.model, uri) } },
                    onWorkshop = {
                        focus.clearFocus(force = true)
                        keyboard?.hide()
                        current.model.closeSurface(owner)
                        workshopProject = ""
                    },
                    onLiveCapture = {
                        focus.clearFocus(force = true)
                        keyboard?.hide()
                        current.model.addLiveCapture(this@EtaChatActivity)
                    },
                )
                workshopProject?.let { project ->
                    EtaWorkshopScreen(runtime, current.model, project, onRoute = { workshopProject = it },
                        onClose = { workshopProject = null }, externalExit = workshopExit, onExitHandled = { workshopExit = null },
                        onCodexLogin = { current.model.loginCodex { uri -> openCodexBrowser(current.model, uri) } })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.hasExtra(EXTRA_ORIGIN) || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (workshopProject != null && surface != null) {
            if (intent.getStringExtra(EXTRA_WORKSHOP) != workshopProject) workshopExit = { openEntry(intent) }
            return
        }
        openEntry(intent)
    }

    private fun openEntry(intent: Intent) {
        intent.getStringExtra(EXTRA_WORKSHOP)?.let {
            surface?.model?.closeSurface(owner)
            workshopProject = it
            if (surface == null) attach(intent.extras)
            return
        }
        setIntent(intent)
        requestedScenario = intent.getStringExtra(EXTRA_SCENARIO)
        workshopProject = null
        attach(intent.extras)
    }

    override fun onStart() {
        super.onStart()
        started = true
        val selected = EtaTasks.current
        if (selected != null && surface != null && surface?.model !== selected && workshopProject == null && openJob?.isActive != true) {
            showChat(selected.taskEntry, selected.sessionId)
        }
        surface?.model?.setSurfaceVisible(workshopProject == null, owner)
    }

    override fun onStop() {
        started = false
        surface?.model?.setSurfaceVisible(false, owner)
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) surface?.model?.closeSurface(owner)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        surface?.let { current ->
            outState.writeEntry(current.entry, current.model.sessionId)
            current.barRequest?.let { initial ->
                outState.putBoolean(EXTRA_BAR_REQUEST, initial && (current.model.loading || current.model.readFailed))
            }
        }
        outState.putString(EXTRA_WORKSHOP, workshopProject)
        super.onSaveInstanceState(outState)
    }

    private fun attach(extras: Bundle?) {
        openJob?.cancel()
        val entry = extras.readEntry()
        val restored = extras?.getString(EXTRA_CONVERSATION)
        if (entry == EtaLaunchContext.Settings && extras?.containsKey(EXTRA_BAR_REQUEST) == true &&
            restored != null && restored != "legacy" && etaConversationIdValid(restored)) {
            openBarRequest(restored, extras.getBoolean(EXTRA_BAR_REQUEST))
            return
        }
        val menuId = entry.widgetMenuConversation(restored)
        val diagnosticTarget = entry.target?.takeIf {
            (menuId != null || entry.origin == EtaEntryOrigin.WidgetError) && EtaOwlFiles.validName(it)
        }
        if (restored == null && diagnosticTarget != null) {
            openJob = lifecycleScope.launch {
                val request = if (menuId == null) getString(R.string.eta_chat_diagnose_widget_prompt) else null
                val draft = withContext(Dispatchers.IO) {
                    etaWidgetDiagnosticDraft(runtime.widgets.dir, diagnosticTarget, request)
                }
                showChat(entry, menuId ?: UUID.randomUUID().toString(), EtaChatSeed(restoreLegacyDraft = false, initialDraft = draft))
            }
            return
        }
        if (menuId != null) {
            showChat(entry, menuId, EtaChatSeed(restoreLegacyDraft = false))
            return
        }
        val requested = restored ?: EtaTasks.current?.takeIf { it.historyTarget == entry.target }?.sessionId
            ?: surface?.takeIf { it.entry.target == entry.target }?.model?.sessionId
        if (requested != null) {
            showChat(entry, requested)
            return
        }
        openJob = lifecycleScope.launch {
            val id = try {
                EtaChatSessions.recentId(applicationContext, entry.target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            showChat(entry, id ?: UUID.randomUUID().toString())
        }
    }

    private fun openBarRequest(id: String, initial: Boolean) {
        val source = EtaTasks.current ?: surface?.model
        val prompt = if (initial) {
            val current = runtime.promptBar.custom?.design
            val instructions = buildString {
                if (current != null) appendLine(getString(R.string.eta_bar79_base))
                append(getString(R.string.eta_bar_request_instructions))
            }
            etaBarRequestPrompt(getString(R.string.eta_bar_request_wish), instructions, current)
        } else null
        val profile = if (source?.profileMissing == true) "legacy" else source?.config?.conversationKey
        val seed = etaBarRequestSeed(prompt, profile, source?.consoleAgent, source?.consoleSettings ?: EtaConsoleSettings())
        val running = surface?.model?.takeIf { it.stopOnChatExit } ?: source?.takeIf { it.stopOnChatExit }
        if (running != null && running.sessionId != id) {
            if (surface?.model !== running) showChat(running.taskEntry, running.sessionId)
            val draft = EtaChatSessions.open(applicationContext, runtime, EtaLaunchContext.Settings, id, seed)
            openJob = lifecycleScope.launch {
                snapshotFlow { draft.loading }.first { !it }
                val message = draft.notice ?: R.string.eta_bar_request_history
                Toast.makeText(this@EtaChatActivity, message, Toast.LENGTH_LONG).show()
            }
        } else showChat(EtaLaunchContext.Settings, id, seed, barRequest = initial)
    }

    private fun showChat(
        entry: EtaLaunchContext, id: String, seed: EtaChatSeed = EtaChatSeed(), hit: EtaHistoryHit? = null, barRequest: Boolean? = null,
    ) {
        val previous = surface
        if (previous?.entry?.target != entry.target || previous?.model?.sessionId != id) {
            previous?.model?.closeSurface(owner)
        }
        val next = EtaTasks.open(applicationContext, runtime, entry, id, seed)
        hit?.let(next::jumpToHistory)
        if (started && workshopProject == null) next.setSurfaceVisible(true, owner)
        surface = Surface(next, entry, ++generation, barRequest)
        requestedScenario?.let {
            requestedScenario = null
            EtaPersonalSelection.showScenario(next, it)
        }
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
        model.closeSurface(owner)
        if (!isTaskRoot || !moveTaskToBack(true)) finish()
    }

    companion object {
        private const val EXTRA_TARGET = "eta_target"
        private const val EXTRA_ORIGIN = "eta_origin"
        private const val EXTRA_SCREEN = "eta_screen"
        private const val EXTRA_PAGE = "eta_page"
        private const val EXTRA_CONVERSATION = "eta_conversation"
        private const val EXTRA_WORKSHOP = "eta_workshop_project"
        private const val EXTRA_SCENARIO = "eta_workspace_scenario"
        private const val EXTRA_BAR_REQUEST = "eta_bar_request"

        internal fun promptBarIntent(context: Context): Intent =
            intent(context, EtaLaunchContext.Settings, UUID.randomUUID().toString()).putExtra(EXTRA_BAR_REQUEST, true)

        internal fun scenarioIntent(context: Context, scenarioId: String): Intent = intent(context, EtaLaunchContext.Settings).apply {
            putExtra(EXTRA_SCENARIO, scenarioId)
            data = Uri.Builder().scheme("omalauncher-eta").authority("scenario").appendPath(scenarioId).build()
        }

        internal fun workshopIntent(context: Context, projectId: String): Intent = intent(context, EtaLaunchContext.Settings).apply {
            putExtra(EXTRA_WORKSHOP, projectId)
            data = Uri.Builder().scheme("omalauncher-eta").authority("workshop").appendPath(projectId).build()
        }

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
