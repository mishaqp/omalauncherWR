package dev.omalauncher.eta

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.Signal
import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class EtaTaskSample(
    val run: EtaRunTelemetry?, val reply: String, val cards: List<EtaToolCard>, val plan: EtaTurnPlan?,
    val team: EtaTeamProgress?, val blocked: Boolean,
)

internal class EtaActiveTask(
    val model: EtaChatModel,
    val record: EtaTaskRecord,
    val ticket: EtaTaskScheduler.Ticket,
    val number: Long,
) {
    var health = EtaTaskHealth(SystemClock.elapsedRealtime())
        private set
    private val watch = model.viewModelScope.launch {
        var previous: EtaTaskSample? = null
        snapshotFlow {
            EtaTaskSample(model.telemetry, model.streamed, model.cards, etaProgressPlan(model.messages),
                model.teamProgress, model.taskQueued || model.etaWaitingForInput())
        }.collect { sample ->
            val old = previous
            val response = old != null && (sample.reply.isNotBlank() && sample.reply != old.reply ||
                !sample.run?.summary.isNullOrBlank() && sample.run.summary != old.run?.summary ||
                sample.run?.firstReply != null && old.run?.firstReply == null ||
                sample.run?.codex?.firstModelActivity != null && old.run?.codex?.firstModelActivity == null)
            health = health.progress(SystemClock.elapsedRealtime(), sample.run, sample.blocked, response)
            previous = sample
        }
    }

    fun network(status: EtaNetworkStatus) {
        if (model.consoleAgent == null && model.config?.isLoopbackEndpoint == true) return
        health = health.network(SystemClock.elapsedRealtime(), status)
    }

    fun stopWatching() = watch.cancel()
}

@MainThread
internal object EtaTasks {
    var current by mutableStateOf<EtaChatModel?>(null)
        private set
    var limit by mutableIntStateOf(2)
        private set
    var records by mutableStateOf<List<EtaTaskRecord>>(emptyList())
        private set
    val active = mutableStateListOf<EtaActiveTask>()
    private var nextNumber = 1L
    private var networkWatch: Job? = null
    private var networkStatus = EtaNetworkStatus.Unknown
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    var last by mutableStateOf<EtaTaskRecord?>(null)
        private set
    var lastAt by mutableLongStateOf(0L)
        private set

    var screenGeneration = 0L
        private set
    val manualControl get() = active.any {
        val phase = it.model.apiControl?.phase
        phase == EtaControlPhase.Manual || phase == EtaControlPhase.TakingOver
    }

    fun invalidateScreens() {
        screenGeneration++
    }

    private lateinit var preferences: SharedPreferences
    private var lowRam = false
    var retryEpoch by mutableStateOf<String?>(null)
        private set
    private val keepWorking = MutableStateFlow(false)
    val unlimited = keepWorking.asStateFlow()
    suspend fun <T> withReaderSlot(work: suspend (parallel: Boolean) -> T): T {
        val ticket = scheduler.submit(writer = false)
        val parallel = !ticket.queued
        if (!parallel) scheduler.finish(ticket)
        return try {
            work(parallel)
        } finally {
            if (parallel) scheduler.finish(ticket)
        }
    }

    private val scheduler = EtaTaskScheduler {
        val heap = java.lang.Runtime.getRuntime()
        etaTaskCapacity(limit, heap.maxMemory() - heap.totalMemory() + heap.freeMemory(), lowRam)
    }

    fun initialize(context: Context) {
        if (::preferences.isInitialized) return
        val app = context.applicationContext
        lowRam = app.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
        preferences = app.getSharedPreferences("eta-work-queue", Context.MODE_PRIVATE)
        limit = preferences.getInt("limit", 2).coerceIn(0, 4)
        keepWorking.value = preferences.getBoolean("unlimited", false)
        retryEpoch = preferences.getString("retry-epoch", null)?.takeIf { keepWorking.value && etaConversationIdValid(it) }
        records = restoreEtaTasks(preferences.getString("records", null))
    }

    fun setUnlimited(context: Context, enabled: Boolean) {
        initialize(context)
        if (!enabled) retryEpoch = null
        keepWorking.value = enabled
        preferences.edit { putBoolean("unlimited", enabled).putString("retry-epoch", retryEpoch) }
    }

    fun setRetryAfterRestart(context: Context, enabled: Boolean) {
        initialize(context)
        if (enabled && !keepWorking.value || enabled == (retryEpoch != null)) return
        retryEpoch = UUID.randomUUID().toString().takeIf { enabled }
        preferences.edit { putString("retry-epoch", retryEpoch) }
    }

    fun continuity(network: EtaAndroidNetwork?, requireValidated: Boolean = false) = EtaContinuity({ unlimited.value }) { pause ->
        awaitEtaRetry(pause, unlimited) {
            network?.awaitConnection(requireValidated)
        }
    }

    fun setLimit(context: Context, value: Int) {
        initialize(context)
        require(value in 0..4)
        limit = value
        preferences.edit { putInt("limit", value) }
        scheduler.drain()
    }

    fun select(model: EtaChatModel) {
        current = model
    }

    fun open(context: Context, runtime: Runtime, entry: EtaLaunchContext, id: String, seed: EtaChatSeed = EtaChatSeed()): EtaChatModel {
        initialize(context)
        return EtaChatSessions.open(context, runtime, entry, id, seed).also {
            it.reopen(entry)
            select(it)
        }
    }

    private fun home(runtime: Runtime) = EtaLaunchContext(EtaEntryOrigin.Home, null, runtime.widgets.layout.screen.key, runtime.widgets.activePage)

    fun newChat(context: Context, runtime: Runtime, seed: EtaChatSeed = EtaChatSeed()): EtaChatModel =
        open(context, runtime, home(runtime), UUID.randomUUID().toString(), seed.copy(restoreLegacyDraft = false))

    suspend fun load(context: Context, runtime: Runtime) {
        if (current != null) return
        initialize(context)
        val id = try {
            EtaChatSessions.recentId(context, null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (current == null) open(context, runtime, home(runtime), id ?: UUID.randomUUID().toString())
    }

    fun fullscreen(context: Context, model: EtaChatModel) {
        select(model)
        context.startActivity(EtaChatActivity.intent(context, model.taskEntry, model.sessionId))
    }

    fun stillActive(task: EtaActiveTask): Boolean {
        val model = task.model
        val activeTurn = active.firstOrNull { it.model === model }?.record
        return task.record.matchesActive(activeTurn, model.sessionId, model.taskEntry, model.running)
    }

    private fun entry(record: EtaTaskRecord) = EtaLaunchContext(
        if (record.target == null) EtaEntryOrigin.Home else EtaEntryOrigin.Widget, record.target, null, null,
    )

    fun show(context: Context, record: EtaTaskRecord) {
        context.startActivity(EtaChatActivity.intent(context, entry(record), record.sessionId))
    }

    suspend fun redraft(context: Context, runtime: Runtime, record: EtaTaskRecord): EtaChatModel? {
        val selected = current ?: return null
        if (!record.repeatable || record.outcome != EtaRunOutcome.Completed || owner(selected) != record.owner) return null
        val seed = withContext(Dispatchers.IO) {
            etaReadChatPart {
                val snapshot = EtaChatStore(context.applicationContext, record.target).archive.history(record.sessionId)
                if (snapshot.inFlight) return@etaReadChatPart null
                val draft = etaRepeatDraft(snapshot.messages, record.turn) ?: return@etaReadChatPart null
                EtaChatSeed(localChat = snapshot.localCodex?.let { EtaLocalChat(agent = it.agent, settings = it.settings) },
                    profileKey = snapshot.profileKey, workspace = snapshot.workspace, initialDraft = draft, restoreLegacyDraft = false)
            }.getOrNull()
        } ?: return null
        if (selected !== current || owner(selected) != record.owner || record !in records) return null
        if (seed.localChat?.agent != selected.consoleAgent) return null
        if (seed.localChat == null && (seed.profileKey == null ||
                seed.profileKey.etaRecipient() != selected.config?.conversationKey.etaRecipient())) return null
        return open(context, runtime, entry(record), UUID.randomUUID().toString(), seed)
    }

    fun owner(model: EtaChatModel) = sha256Hex(etaPersonalOwner(model).toByteArray())

    fun submit(context: Context, model: EtaChatModel, prompt: EtaMessage, writer: Boolean): EtaActiveTask {
        initialize(context)
        val turn = requireNotNull(prompt.artifactTurnId)
        val record = EtaTaskRecord(model.sessionId, model.historyTarget, owner(model), turn, System.currentTimeMillis(),
            repeatable = etaRepeatDraft(listOf(prompt), turn) != null)
        val task = EtaActiveTask(model, record, scheduler.submit(writer), nextNumber++)
        active.add(task)
        task.network(networkStatus)
        if (networkWatch?.isActive != true) networkWatch = scope.launch {
            val network = EtaAndroidNetwork(context.applicationContext)
            network.changes().collect {
                val next = network.current(requireValidated = true)
                if (next != networkStatus) {
                    networkStatus = next
                    active.forEach { it.network(next) }
                }
            }
        }
        LauncherDiagnostics.event(Area.Tasks, Signal.Start, active.size)
        last = null
        persist(etaRememberTask(records, record))
        return task
    }

    fun park(task: EtaActiveTask, paused: Boolean) {
        check(if (paused) scheduler.park(task.ticket) else scheduler.rejoin(task.ticket))
        LauncherDiagnostics.event(Area.Tasks, if (paused) Signal.Paused else Signal.Resume)
    }

    fun finish(task: EtaActiveTask, outcome: EtaRunOutcome, duration: Long, proof: EtaCompletionProof?) {
        if (!active.remove(task)) return
        task.stopWatching()
        if (active.isEmpty()) {
            networkWatch?.cancel()
            networkWatch = null
            networkStatus = EtaNetworkStatus.Unknown
        }
        LauncherDiagnostics.event(Area.Tasks, Signal.Stop, active.size)
        val record = task.record.copy(outcome = outcome, duration = duration.coerceAtLeast(0), proof = proof)
        lastAt = SystemClock.elapsedRealtime()
        last = record
        persist(etaRememberTask(records, record))
        scheduler.finish(task.ticket)
    }

    fun forget(model: EtaChatModel) {
        if (!::preferences.isInitialized) return
        fun belongs(row: EtaTaskRecord) = row.sessionId == model.sessionId && row.target == model.historyTarget
        persist(records.filterNot(::belongs))
        if (last?.let(::belongs) == true) last = null
    }

    private fun persist(value: List<EtaTaskRecord>) {
        records = value
        preferences.edit { putString("records", etaTaskArchive(records)) }
    }
}

@Composable
internal fun rememberEtaTask(runtime: Runtime, visible: Boolean = true): EtaChatModel? {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val model = EtaTasks.current
    LaunchedEffect(runtime, visible) { if (visible) EtaTasks.load(context, runtime) }
    if (model != null && visible) {
        val owner = remember(model) { Any() }
        LifecycleStartEffect(model) {
            model.setSurfaceVisible(true, owner)
            onStopOrDispose { model.setSurfaceVisible(false, owner) }
        }
        DisposableEffect(model) {
            onDispose { model.closeSurface(owner) }
        }
    }
    return model
}
