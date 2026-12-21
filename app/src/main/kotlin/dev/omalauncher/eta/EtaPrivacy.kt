package dev.omalauncher.eta

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaPrivacyProfile { Ordinary, Developer, Custom }

internal enum class EtaPrivacyDecision { Allow, Confirm, Deny }

internal class EtaToolAuthorization(private val key: String, private val workspace: String?, private val confirmed: Boolean) {
    fun permits(owner: String, project: String?, decision: EtaPrivacyDecision) =
        key == owner && workspace == project && when (decision) {
            EtaPrivacyDecision.Allow -> true
            EtaPrivacyDecision.Confirm -> confirmed
            EtaPrivacyDecision.Deny -> false
        }
}

internal const val ETA_TERMINAL_PREFIX = "eta-terminal-"
internal const val ETA_WINDOW_PREFIX = "eta-window-"
internal const val ETA_WINDOW_IMAGE = "window_image"
internal const val ETA_TERMINAL_TEXT = "terminal_text"

internal fun EtaAttachment.privacySource(): String? = when {
    this is EtaAttachment.Image && name.startsWith(ETA_WINDOW_PREFIX) -> ETA_WINDOW_IMAGE
    this is EtaAttachment.Text && name.startsWith(ETA_TERMINAL_PREFIX) -> ETA_TERMINAL_TEXT
    else -> null
}

internal data class EtaPrivacyPolicy(
    val profile: EtaPrivacyProfile = EtaPrivacyProfile.Ordinary,
    val disabled: Set<String> = emptySet(),
) {
    fun allowed(tool: String): Boolean {
        if (profile != EtaPrivacyProfile.Custom) return true
        if (tool in disabled) return false
        if (tool == ANDROID_IMAGE && ETA_WINDOW_IMAGE in disabled) return false
        if (tool == ANDROID_ACTION && ANDROID_READ in disabled && !allowed(ANDROID_IMAGE)) return false
        if (tool == ANDROID_ROOT_RUN) return allowed("arch_run")
        return tool != "arch_run" || disabled.none { it in shellFileTools }
    }

    fun workspaceAllowed(actions: JSONArray): Boolean {
        if (!allowed("workspace_change") || actions.length() !in 1..16) return false
        for (i in 0 until actions.length()) {
            val action = actions.optJSONObject(i) ?: return false
            when (action.optString("op").trim()) {
                "development", "battery", "owl" -> if (!allowed("owl_write")) return false
                "create" -> if (action.has("kind") && action.optString("kind").trim() != "oml") return false
                "pin", "folder" -> Unit
                else -> return false
            }
        }
        return true
    }

    fun decision(tool: String, args: JSONObject, workspace: String? = null, fullRoot: Boolean = false): EtaPrivacyDecision {
        if (!allowed(tool)) return EtaPrivacyDecision.Deny
        if (tool == ANDROID_ROOT_RUN && !fullRoot) return EtaPrivacyDecision.Deny
        if ((tool in shellFileTools || tool == ANDROID_ROOT_RUN) && (privateLocation(args) || restricted.containsMatchIn(workspace.orEmpty()))) return EtaPrivacyDecision.Deny
        if (fullRoot && (tool == ANDROID_ROOT_RUN || tool == "arch_run" || tool in shellFileTools)) return EtaPrivacyDecision.Allow
        val confirmation = when (tool) {
            ANDROID_READ, ANDROID_IMAGE, ANDROID_ACTION -> true
            "arch_run", "arch_install_package" -> true
            "arch_write_file" -> profile != EtaPrivacyProfile.Developer || workspace == null ||
                args.has("base_sha256") || args.has("cwd") ||
                args.optString("path").startsWith('/') || args.optString("path").split('/').any { it.startsWith('.') }
            "arch_read_file", "arch_read_files", "arch_search_files" -> outsideProject(args, workspace)
            "arch_list_apps", "android_list_apps",
            "android_open_app", "arch_open_app", "workspace_change", "workspace_state", "home_capture",
            ETA_RECALL, "launcher_state", "owl_list", "owl_read", "owl_write" -> false
            else -> true
        }
        return if (confirmation) EtaPrivacyDecision.Confirm else EtaPrivacyDecision.Allow
    }

    private fun privateLocation(args: JSONObject) = anyPath(args, restricted::containsMatchIn)

    private fun outsideProject(args: JSONObject, workspace: String?): Boolean {
        val root = (workspace ?: EtaWorkspace.HOME).trimEnd('/')
        return anyPath(args) { path ->
            path.startsWith('/') && (root.isEmpty() || path != root && !path.startsWith("$root/")) ||
                path.split('/').any { it != "." && it.startsWith('.') }
        }
    }

    private fun anyPath(args: JSONObject, check: (String) -> Boolean): Boolean {
        if (check(args.optString("path")) || check(args.optString("cwd"))) return true
        val paths = args.optJSONArray("paths") ?: return false
        return (0 until paths.length()).any { check(paths.optString(it)) }
    }

    private companion object {
        val shellFileTools = setOf("arch_read_file", "arch_read_files", "arch_search_files", "arch_write_file", "arch_install_package")
        val restricted = Regex(
            """(?:^|/)(?:\.ssh|\.gnupg|\.aws|\.kube|\.netrc|\.env(?:\.[^/]*)?|\.git-credentials|\.npmrc|(?:\.[^/]*)?_history|id_(?:rsa|ed25519)|[^/]+\.(?:p12|pfx|pem|jks|keystore)|shadow|environ|auth\.json|credentials\.json|\.git/config|\.config/gh/hosts\.yml)(?:$|/)""",
            RegexOption.IGNORE_CASE,
        )
    }
}

internal fun EtaChatModel.privacyKey(): String {
    val account = consoleAgent?.let { "console:" + it.bin } ?: config?.conversationKey.etaRecipient() ?: "offline"
    return sha256Hex(account.toByteArray())
}

internal data class EtaPrivacySnapshot(val owner: String, val policy: EtaPrivacyPolicy) {
    fun matches(currentOwner: String, current: EtaPrivacyPolicy) = owner == currentOwner && policy == current

    fun isCurrent(context: Context, model: EtaChatModel) = matches(model.privacyKey(), EtaPrivacy.load(context, owner))
}

internal object EtaPrivacy {
    private val pending = mutableStateMapOf<EtaChatModel, Request>()
    var revision by mutableLongStateOf(0L)
        private set

    internal class Request(
        val key: String, val tool: String, val project: String, val detail: String,
        val answer: CompletableDeferred<Boolean> = CompletableDeferred(),
    )

    private fun prefs(context: Context) = context.getSharedPreferences("eta-workspace-policy", Context.MODE_PRIVATE)

    fun load(context: Context, key: String): EtaPrivacyPolicy {
        val store = prefs(context)
        val profile = store.getString("profile.$key", null)
        return EtaPrivacyPolicy(
            EtaPrivacyProfile.entries.firstOrNull { it.name == profile } ?: EtaPrivacyProfile.Ordinary,
            store.getStringSet("disabled.$key", null).orEmpty().toSet(),
        )
    }

    fun save(context: Context, key: String, policy: EtaPrivacyPolicy) {
        prefs(context).edit {
            putString("profile.$key", policy.profile.name)
            putStringSet("disabled.$key", policy.disabled)
        }
        revision++
        pending.values.filter { it.key == key }.forEach { it.answer.complete(false) }
    }

    fun allowed(context: Context, name: String, model: EtaChatModel): Boolean =
        load(context, model.privacyKey()).allowed(name)

    fun filesAllowed(context: Context, model: EtaChatModel, items: List<EtaAttachment>): Boolean =
        items.all { item -> item.privacySource()?.let { allowed(context, it, model) } != false }

    fun workspaceAllowed(context: Context, model: EtaChatModel, actions: JSONArray): Boolean =
        load(context, model.privacyKey()).workspaceAllowed(actions)

    fun pending(model: EtaChatModel) = pending[model] != null

    fun request(model: EtaChatModel) = pending[model]

    suspend fun authorize(context: Context, model: EtaChatModel, name: String, arguments: JSONObject, fullRoot: Boolean = false): EtaToolAuthorization? =
        withContext(Dispatchers.Main.immediate) {
            val key = model.privacyKey()
            val policy = load(context, key)
            val workspace = model.workspace
            if (fullRoot) {
                val text = arguments.toString()
                if (text.length > 98_304 || text.codePoints().anyMatch(::etaHiddenFormat) ||
                    model.credentials.any { it.hasSecretIn(text) }) return@withContext null
            }
            when (policy.decision(name, arguments, workspace, fullRoot)) {
                EtaPrivacyDecision.Allow -> EtaToolAuthorization(key, workspace, confirmed = false)
                EtaPrivacyDecision.Deny -> null
                EtaPrivacyDecision.Confirm -> {
                    if (pending(model)) return@withContext null
                    val text = arguments.toString(2)
                    if (text.length > 98_304 || text.codePoints().anyMatch(::etaHiddenFormat) ||
                        model.credentials.any { it.hasSecretIn(text) }) return@withContext null
                    val ask = Request(key, name, model.projectWorkspace, text)
                    pending[model] = ask
                    try {
                        model.awaitingWorkspaceDecision(true)
                        val approved = withTimeoutOrNull(300_000L) { ask.answer.await() } == true && key == model.privacyKey() &&
                            workspace == model.workspace && !model.profileMissing && load(context, key) == policy &&
                            context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false
                        if (approved) EtaToolAuthorization(key, workspace, confirmed = true) else null
                    } finally {
                        pending.remove(model)
                        model.awaitingWorkspaceDecision(false)
                    }
                }
            }
        }
}

private fun etaHiddenFormat(point: Int) = Character.getType(point) == Character.FORMAT.toInt()

internal fun etaTerminalExcerpt(text: String): String? {
    if (text.isBlank() || text.contains("PRIVATE KEY-----", ignoreCase = true)) return null
    val tail = text.trimEnd().takeLast(6_145)
    val lines = if (tail.length == 6_145) tail.substringAfter('\n', "") else tail
    val clean = buildString(lines.length) {
        lines.codePoints().forEach { point ->
            if (point == '\t'.code || point == '\n'.code || !Character.isISOControl(point) && !etaHiddenFormat(point)) appendCodePoint(point)
        }
    }
    if (clean.contains("PRIVATE KEY-----", ignoreCase = true)) return null
    return clean.lineSequence().toList().takeLast(48).joinToString("\n") { line ->
        if (terminalSecret.containsMatchIn(line)) "[redacted]" else line
    }.trim().takeIf { it.isNotBlank() }
}

private val terminalSecret = Regex(
    """(?i)(?:api[_-]?key|password|passphrase|access[_-]?key|secret|token|authorization|cookie|bearer|(?:sk-|gh[pousr]_|github_pat_)[a-z0-9_-]{12}|://[^/\s:]+:[^/\s]+@|[a-z0-9+/=_-]{40,})""",
)
