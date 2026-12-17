package dev.omalauncher.eta

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaPrivacyProfile { Ordinary, Developer, Custom }

internal enum class EtaPrivacyDecision { Allow, Confirm, Deny }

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
        return tool != "arch_run" || disabled.none { it in shellFileTools }
    }

    fun workspaceAllowed(actions: JSONArray, guest: (Int?, Int) -> TileContent?): Boolean {
        if (!allowed("workspace_change") || actions.length() !in 1..16) return false
        for (i in 0 until actions.length()) {
            val action = actions.optJSONObject(i) ?: return false
            val tool = when (action.optString("op").trim()) {
                "development", "battery", "owl" -> "owl_write"
                "add" -> when (action.optString("kind").trim()) {
                    "android" -> "android_open_app"
                    "linux" -> "arch_open_app"
                    else -> continue
                }
                "open", "return" -> {
                    val page = (action.opt("page") as? Number)?.toInt()
                    val slot = (action.opt("slot") as? Number)?.toInt() ?: return false
                    when (guest(page, slot)) {
                        TileContent.Android -> "android_open_app"
                        TileContent.Linux -> "arch_open_app"
                        else -> return false
                    }
                }
                else -> continue
            }
            if (!allowed(tool)) return false
        }
        return true
    }

    fun decision(tool: String, args: JSONObject, workspace: String? = null): EtaPrivacyDecision {
        if (!allowed(tool)) return EtaPrivacyDecision.Deny
        if (tool in shellFileTools && (privateLocation(args) || restricted.containsMatchIn(workspace.orEmpty()))) return EtaPrivacyDecision.Deny
        val confirmation = when (tool) {
            "arch_run", "arch_install_package" -> true
            "arch_write_file" -> profile != EtaPrivacyProfile.Developer || workspace == null ||
                args.has("base_sha256") || args.has("cwd") ||
                args.optString("path").startsWith('/') || args.optString("path").split('/').any { it.startsWith('.') }
            "arch_read_file", "arch_read_files", "arch_search_files" -> outsideProject(args, workspace)
            "arch_list_apps", "android_list_apps",
            "android_open_app", "arch_open_app", "workspace_change", "workspace_state", "home_capture",
            "launcher_state", "owl_list", "owl_read", "owl_write" -> false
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

internal object EtaPrivacy {
    private val pending = mutableStateMapOf<EtaChatModel, Request>()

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
        pending.values.filter { it.key == key }.forEach { it.answer.complete(false) }
    }

    fun allowed(context: Context, name: String, model: EtaChatModel): Boolean =
        load(context, model.privacyKey()).allowed(name)

    fun filesAllowed(context: Context, model: EtaChatModel, items: List<EtaAttachment>): Boolean =
        items.all { item -> item.privacySource()?.let { allowed(context, it, model) } != false }

    fun workspaceAllowed(context: Context, model: EtaChatModel, actions: JSONArray): Boolean =
        load(context, model.privacyKey()).workspaceAllowed(actions) { page, index ->
            val runtime = model.runtime
            val scene = runtime.widgets.hyprLayout(page ?: runtime.widgets.activePage)
            val slot = HyprWindow.entries.getOrNull(index)
            when {
                scene == null || slot == null -> null
                runtime.androidWindows.tile(scene.id, slot) != null -> TileContent.Android
                runtime.wm.tile?.let { it.pageId == scene.id && it.kind == slot } == true -> TileContent.Linux
                else -> scene.spec(slot).content
            }
        }

    fun pending(model: EtaChatModel) = pending[model] != null

    fun request(model: EtaChatModel) = pending[model]

    suspend fun authorize(context: Context, model: EtaChatModel, name: String, arguments: JSONObject): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val key = model.privacyKey()
            val policy = load(context, key)
            val workspace = model.workspace
            when (policy.decision(name, arguments, workspace)) {
                EtaPrivacyDecision.Allow -> true
                EtaPrivacyDecision.Deny -> false
                EtaPrivacyDecision.Confirm -> {
                    if (pending(model)) return@withContext false
                    val text = arguments.toString(2)
                    if (text.length > 98_304 || text.any { it.category == CharCategory.FORMAT } ||
                        model.credentials.any { it.hasSecretIn(text) }) return@withContext false
                    val ask = Request(key, name, model.projectWorkspace, text)
                    pending[model] = ask
                    try {
                        model.awaitingWorkspaceDecision(true)
                        withTimeoutOrNull(300_000L) { ask.answer.await() } == true && key == model.privacyKey() &&
                            workspace == model.workspace && !model.profileMissing && load(context, key) == policy &&
                            context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false
                    } finally {
                        pending.remove(model)
                        model.awaitingWorkspaceDecision(false)
                    }
                }
            }
        }
}

internal fun etaTerminalExcerpt(text: String): String? {
    if (text.isBlank() || text.contains("PRIVATE KEY-----", ignoreCase = true)) return null
    val tail = text.trimEnd().takeLast(6_145)
    val clean = (if (tail.length == 6_145) tail.substringAfter('\n', "") else tail)
        .filterNot { it.isISOControl() && it != '\t' && it != '\n' || it.category == CharCategory.FORMAT }
    if (clean.contains("PRIVATE KEY-----", ignoreCase = true)) return null
    return clean.lineSequence().toList().takeLast(48).joinToString("\n") { line ->
        if (terminalSecret.containsMatchIn(line)) "[redacted]" else line
    }.trim().takeIf { it.isNotBlank() }
}

private val terminalSecret = Regex(
    """(?i)(?:api[_-]?key|password|passphrase|access[_-]?key|secret|token|authorization|cookie|bearer|(?:sk-|gh[pousr]_|github_pat_)[a-z0-9_-]{12}|://[^/\s:]+:[^/\s]+@|[a-z0-9+/=_-]{40,})""",
)
