package dev.omalauncher.eta

import android.app.KeyguardManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import dev.omalauncher.R
import dev.omalauncher.widgets.lang.OwlKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal class EtaWorkspaceReview(
    val owner: String,
    val actions: JSONArray,
    val plan: EtaDeskPlan?,
    val file: EtaWorkspaceFile?,
    val request: JSONArray = actions,
    val approval: CompletableDeferred<Boolean> = CompletableDeferred(),
) {
    val operation = request.optJSONObject(0)?.optString("op").takeIf { request.length() == 1 }
    val development get() = operation == "development" && file?.source == ETA_MONITOR
    val safeTemplate get() = development && request.getJSONObject(0).length() == 1 &&
        plan?.before?.getJSONArray("pages")?.length() == 0 || plan == null && file?.source == ETA_SAMPLE_APP

    fun initialText(): String = when {
        development -> actions.getJSONObject(1).getString("url")
        operation == "owl" -> request.getJSONObject(0).getString("source")
        else -> request.toString(2)
    }
}

internal fun etaWorkspacePending(model: EtaChatModel) = model.tools.desk.review != null || EtaPrivacy.pending(model)

internal class EtaWorkspaceController(private val model: EtaChatModel) {
    private val runtime get() = model.runtime
    private val context get() = runtime.context
    private var diffs = EtaWorkspaceDiff()
    private var viewer: String? = null
    var review by mutableStateOf<EtaWorkspaceReview?>(null)
        private set
    private var applied by mutableStateOf<EtaWorkspaceReview?>(null)
    val result get() = applied?.takeIf {
        it.owner == model.privacyKey() && (status == R.string.eta_ws_applied || status == R.string.eta_console_busy)
    }
    var status by mutableStateOf<Int?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    private fun snapshot(page: Int?) = EtaDesk.read(runtime, page).apply {
        if (page != null && EtaPrivacy.allowed(context, "arch_read_file", model)) {
            put("project", model.projectWorkspace.substringAfterLast('/').take(80))
        }
    }

    fun state(args: JSONObject): EtaToolResult = try {
        require(args.only("page", "help", "since"))
        val page = if (args.has("page")) args.getInt("page") else null
        if (viewer != model.privacyKey()) {
            diffs = EtaWorkspaceDiff()
            viewer = model.privacyKey()
        }
        val data = diffs.encode(snapshot(page), page, args.opt("since") as? String, args.optBoolean("help"))
        val text = data.toString()
        if (model.credentials.any { it.hasSecretIn(text) }) etaError("A private value was omitted. Request a different page.")
        else EtaToolResult(text)
    } catch (_: Exception) {
        etaError("Check workspace_state page number or wait for the launcher to finish loading.")
    }

    private fun allowed(user: String) = user == model.privacyKey() && !model.profileMissing &&
        EtaPrivacy.allowed(context, "workspace_change", model) &&
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != true

    private suspend fun prepare(actions: JSONArray, user: String): EtaWorkspaceReview {
        require(EtaPrivacy.workspaceAllowed(context, model, actions))
        require(actions.length() in 1..16 && actions.toString().length <= 98_304)
        val single = actions.optJSONObject(0)?.takeIf { actions.length() == 1 }
        val op = single?.optString("op")
        val source = when (op) {
            "development" -> ETA_MONITOR
            "battery" -> ETA_BATTERY
            "owl" -> requireNotNull(single).getString("source")
            else -> null
        }
        if (source == null) return EtaWorkspaceReview(user, actions, EtaDesk.plan(runtime, actions), null)
        require(EtaPrivacy.allowed(context, "owl_write", model))
        require(model.credentials.none { it.hasSecretIn(source) })
        requireNotNull(single)
        require(when (op) {
            "development" -> single.only("op", "url")
            "battery" -> single.only("op", "page")
            else -> single.only("op", "page", "source")
        })
        val kind = requireNotNull(OwlKind.of(source))
        val page = if (single.has("page")) {
            val value = single.opt("page")
            require(value is Number && value.toDouble() == value.toInt().toDouble() && value.toInt() in 1..99)
            value.toInt()
        } else runtime.widgets.activePage
        val url = if (op == "development") {
            val raw = if (single.has("url")) single.opt("url") else "https://developer.android.com/"
            require(raw is String && model.credentials.none { it.hasSecretIn(raw) })
            etaDevelopmentUrl(raw)
        } else null
        val preview = EtaWidgetSandbox(context, runtime).workspace(source)
        val file = if (url == null) EtaWorkspaceFile(source, kind, preview) else withContext(Dispatchers.IO) {
            EtaWorkspaceFile.development(context, url, preview)
        }
        if (kind == OwlKind.App && !single.has("page")) return EtaWorkspaceReview(user, actions, null, file)
        val edit = if (url != null) {
            JSONArray().put(JSONObject().put("op", "create").put("kind", "oml"))
                .put(JSONObject().put("op", "development").put("page", 0).put("value", file.name).put("url", url))
        } else JSONArray().put(JSONObject().put("op", "pin").put("value", file.name).put("page", page))
        return EtaWorkspaceReview(user, edit, EtaDesk.plan(runtime, edit, file.drafts), file, actions)
    }

    suspend fun revise(current: EtaWorkspaceReview, text: String): Boolean {
        if (review !== current || current.approval.isCompleted || !allowed(current.owner)) return false
        return try {
            val actions = etaRevisePlan(current.request, text)
            val replacement = prepare(actions, current.owner)
            if (review !== current || current.approval.isCompleted || !allowed(current.owner)) return false
            review = EtaWorkspaceReview(current.owner, replacement.actions, replacement.plan, replacement.file,
                actions, current.approval)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun staged(file: EtaWorkspaceFile?, action: suspend () -> Unit) {
        val names = file?.takeIf { it.kind == OwlKind.Widget }?.names.orEmpty()
        suspend fun stage(index: Int) {
            if (index == names.size) action()
            else runtime.widgets.stagePlacement(names[index]) { stage(index + 1) }
        }
        stage(0)
    }

    private suspend fun remove(file: EtaWorkspaceFile) {
        val root = runtime.widgets.dir
        val names = file.names
        withContext(Dispatchers.IO) { file.remove(root) }
        val removed = withTimeoutOrNull(12_000) {
            snapshotFlow { runtime.widgets.specs.none { it.file.name in names } }.first { it }
        }
        check(removed == true) { "Waiting for OML to refresh its widgets." }
    }

    private suspend fun install(change: EtaWorkspaceReview) {
        require(EtaPrivacy.workspaceAllowed(context, model, change.request))
        val root = runtime.widgets.dir
        val file = change.file
        val engine = runtime.widgets
        if (file != null) {
            require(EtaPrivacy.allowed(context, "owl_write", model))
            withContext(Dispatchers.IO) { file.publish(root) }
        }
        try {
            if (file != null) {
                val drafts = file.drafts
                val ready = withTimeoutOrNull(12_000) {
                    snapshotFlow {
                        drafts.all { (name, draft) ->
                            engine.specs.any { it.file.name == name && it.kind == draft.kind && it.program != null &&
                                (engine.instance(it) != null || draft.terminal && engine.waitsForLinux(it)) }
                        }
                    }.first { it }
                }
                check(ready == true && withContext(Dispatchers.IO) { file.unchanged(root) })
                require(allowed(change.owner) && EtaPrivacy.allowed(context, "owl_write", model))
            }
            change.plan?.let { EtaDesk.apply(runtime, it) }
        } catch (failure: Exception) {
            if (file != null) remove(file)
            throw failure
        }
    }

    fun local(command: String) {
        if (busy) return
        model.viewModelScope.launch {
            val actions = runCatching { etaLocalActions(command, runtime.widgets.activePage) }.getOrNull()
            if (actions == null) status = R.string.eta_ws_invalid
            else change(JSONObject().put("actions", actions))
        }
    }

    suspend fun change(args: JSONObject): EtaToolResult {
        if (busy) return etaError("A workspace change is already pending in this chat.")
        val user = model.privacyKey()
        if (!allowed(user)) {
            status = R.string.eta_ws_denied
            return etaError("Workspace unavailable, locked or permission denied.")
        }
        busy = true
        status = R.string.eta_ws_checking
        var attempted = false
        try {
            require(args.only("actions", "revision"))
            if (args.has("revision")) require(viewer == user && diffs.matches(args.getString("revision"), ::snapshot)) { "Stale workspace state." }
            val initial = prepare(args.getJSONArray("actions"), user)
            review = initial
            status = null
            model.awaitingWorkspaceDecision(true)
            val approved = withTimeoutOrNull(300_000) { initial.approval.await() } == true
            model.awaitingWorkspaceDecision(false)
            val change = requireNotNull(review)
            review = null
            if (!approved) {
                status = R.string.eta_ws_canceled
                return etaError("Plan canceled. No changes were made. Do not retry.")
            }
            status = R.string.eta_ws_applying
            EtaWorkspaceWrites.mutex.withLock {
                currentCoroutineContext().ensureActive()
                require(allowed(user))
                attempted = true
                withContext(NonCancellable) {
                    staged(change.file) { install(change) }
                    applied = change
                    status = R.string.eta_ws_applied
                }
            }
            val receipt = JSONObject().put("status", "applied")
                .putOpt("file", change.file?.name).putOpt("sha256", change.file?.preview?.sha)
                .put("operations", change.actions.length())
            if (change.development) receipt.put("files", JSONArray(requireNotNull(change.file).names))
            if (initial !== change) receipt.put("userEdited", true)
            return EtaToolResult(receipt.toString())
        } catch (cancelled: CancellationException) {
            if (!attempted) status = R.string.eta_ws_canceled
            throw cancelled
        } catch (failure: Exception) {
            status = if (attempted) R.string.eta_ws_stale else R.string.eta_ws_invalid
            val detail = (failure as? IllegalArgumentException)?.message?.take(240)
            return EtaToolResult(detail ?: "Could not apply this plan. Inspect workspace_state before continuing.",
                isError = true, outcomeUnknown = attempted)
        } finally {
            if (review != null) model.awaitingWorkspaceDecision(false)
            review = null
            busy = false
        }
    }

    fun undo() {
        val change = result ?: return
        if (busy || change.plan == null) return
        busy = true
        model.viewModelScope.launch {
            try {
                EtaWorkspaceWrites.mutex.withLock {
                    require(allowed(change.owner))
                    val root = runtime.widgets.dir
                    val file = change.file
                    if (file != null) {
                        require(EtaPrivacy.allowed(context, "owl_write", model))
                        require(withContext(Dispatchers.IO) { file.unchanged(root) })
                    }
                    withContext(NonCancellable) {
                        require(allowed(change.owner) && EtaPrivacy.workspaceAllowed(context, model, change.request))
                        staged(file) {
                            if (!EtaDesk.undo(runtime, change.plan)) {
                                status = R.string.eta_console_busy
                                return@staged
                            }
                            if (file != null) remove(file)
                            applied = null
                            status = R.string.eta_ws_reverted
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = R.string.eta_ws_stale
            } finally {
                busy = false
            }
        }
    }

    fun dismiss() {
        if (!busy) {
            status = null
            applied = null
        }
    }
}
