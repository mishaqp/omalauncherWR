package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.ScreenAgent
import dev.omalauncher.system.ScreenApps
import kotlinx.coroutines.NonCancellable
import dev.omalauncher.linux.run
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val APP_BACKGROUND = "Eta is in the background. Reopen this chat before opening an app window."

internal suspend fun etaLaunchApp(
    canPresentWindows: () -> Boolean,
    denied: () -> EtaToolResult?,
    refresh: (suspend () -> Unit)? = null,
    launch: suspend () -> EtaToolResult,
): EtaToolResult {
    fun blocked() = if (canPresentWindows()) denied() else etaError(APP_BACKGROUND)
    if (refresh != null) {
        blocked()?.let { return it }
        refresh()
    }
    currentCoroutineContext().ensureActive()
    return blocked() ?: launch()
}

internal class LauncherEtaTools(
    private val runtime: Runtime,
    private val context: Context,
    entry: EtaLaunchContext = EtaLaunchContext.Settings,
    private val canPresentWindows: () -> Boolean = { true },
    private val captureHome: (suspend (Int) -> EtaAttachment.Image?)? = null,
    private val model: EtaChatModel? = null,
) : EtaTools {
    private var entry = entry
    private val target = entry.target
    private var workspace: String? = null
    override val executionWorkspace get() = workspace
    private val owl by lazy { EtaOwlTools(runtime, context, target) }
    private val arch by lazy { EtaArchTools(runtime) { workspace } }
    private val modules by lazy { listOf(owl, arch, EtaAndroidAppTools(runtime, context)) }
    private val routed by lazy { modules.flatMap { module -> module.specs.map { it.name to module } }.toMap() }
    private var screen: EtaAndroidScreen? = null
    private var screenGeneration = 0L
    private var trustedScreen: EtaAppGrant? = null
    val canHandOver get() = screenSpecs.isNotEmpty() && ScreenAgent.control != null
    private val interrupted get() = model?.apiControl?.redirected == true
    private val screenSpecs by lazy {
        if (target == null && model != null && ScreenAgent.declared(context)) etaScreenSpecs else emptyList()
    }
    private var vision = false
    private var captureDeclined = false
    internal val desk by lazy { EtaWorkspaceController(requireNotNull(model)) }
    private val workspaceTools by lazy { if (model != null && target == null) etaWorkspaceSpecs + etaRecallSpec else emptyList() }
    private var permit: EtaRootPermit? = null
    private var recipient: String? = null
    override val specs get() = if (permit?.valid == true) ordinarySpecs + arch.rootSpec else ordinarySpecs
    private val ordinarySpecs by lazy {
        workspaceTools + screenSpecs + nativeSpecs() + modules.flatMap(EtaTools::specs) + if (target == null && captureHome != null) {
            listOf(EtaToolSpec("home_capture",
                "Ask the user to share one current launcher frame for visual verification of the active main grid. " +
                    "Text-only connections receive pixel statistics only. Respect denial.",
                JSONObject("""{"type":"object","additionalProperties":false,"required":["page"],"properties":{"page":{"type":"integer","minimum":1}}}""")))
        } else emptyList()
    }

    suspend fun checkWorkspace(path: String): EtaWorkspaceCheck = arch.checkWorkspace(path)

    fun prepare(value: EtaLaunchContext, prompt: String, selectedWorkspace: String?, acceptsImages: Boolean = false) {
        require(value.target == target)
        entry = value
        recipient = model?.privacyKey()
        permit = model?.activeApiRoot?.takeIf { target == null && it.valid && it.owner == model.apiRootOwner() }
        endScreenSession()
        vision = acceptsImages
        captureDeclined = false
        workspace = selectedWorkspace
        arch.beginRequest()
        owl.usePrompt(prompt)
    }

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = withContext(Dispatchers.Main.immediate) {
        if (interrupted) return@withContext etaError("User intervened. Not started.")
        if (model != null && (model.profileMissing || recipient != model.privacyKey())) return@withContext etaError("Account changed.")
        if ((name == "android_open_app" || name == "arch_open_app") && !canPresentWindows()) {
            return@withContext etaError(APP_BACKGROUND)
        }
        if (name in etaScreenTools) return@withContext screenTool(name, arguments)
        val owner = model?.privacyKey()
        val access = permit?.takeIf { name == ANDROID_ROOT_RUN || name.startsWith("arch_") }
        fun trusted() = access != null && access.valid && model != null && model.activeApiRoot === access &&
            model.apiRootOwner() == access.owner && workspace == model.workspace &&
            EtaPrivacy.load(context, access.owner).allowed(ANDROID_ROOT_RUN)
        if ((name == ANDROID_ROOT_RUN || access != null) && !trusted()) {
            return@withContext etaError("Android root is unavailable for this request. Do not retry.")
        }
        val authorization = model?.let { EtaPrivacy.authorize(context, it, name, arguments, access != null) }
        if (model != null && authorization == null) {
            return@withContext etaError("Permission declined. Do not retry or use another tool to bypass the decision.")
        }
        if (interrupted) return@withContext etaError("User intervened. Not started.")
        if (owner != model?.privacyKey()) return@withContext etaError("Account changed.")
        if (name == ETA_RECALL && target == null && model != null) {
            if (!canPresentWindows() || model.credentials.any { it.hasSecretIn(arguments.toString()) }) {
                return@withContext etaError("History selection requires a visible chat and a non-sensitive query.")
            }
            val chosen = model.recall.select(arguments, etaPersonalOwner(model))
            return@withContext if (interrupted || owner != model.privacyKey() || !EtaPrivacy.allowed(context, name, model)) {
                etaError("History access withdrawn.")
            } else chosen
        }
        if (workspaceTools.any { it.name == name }) {
            val controller = requireNotNull(model).tools.desk
            return@withContext if (name == "workspace_state") controller.state(arguments) else controller.change(arguments)
        }
        if (name in setOf(ANDROID_ROOT_RUN, "arch_run", "arch_write_file", "arch_install_package", "arch_open_app", "android_open_app", "owl_write")) {
            fun stillAuthorized(): Boolean {
                val chat = model ?: return true
                if (chat.profileMissing || workspace != chat.workspace) return false
                val key = chat.privacyKey()
                val decision = EtaPrivacy.load(context, key).decision(name, arguments, workspace, access != null)
                return authorization?.permits(key, workspace, decision) == true
            }
            fun denied() = when {
                interrupted || name == "android_open_app" && EtaTasks.manualControl -> etaError("User intervened. Not started.")
                !stillAuthorized() -> etaError("Permission withdrawn.")
                access != null && !trusted() -> etaError("Root permission withdrawn.")
                else -> null
            }
            return@withContext EtaWorkspaceWrites.mutex.withLock {
                if (name == "android_open_app") return@withLock etaLaunchApp(canPresentWindows, ::denied) { invokeTool(name, arguments) }
                if (name == "arch_open_app") return@withLock openApp(arguments, ::denied)
                denied()?.let { return@withLock it }
                if (name == ANDROID_ROOT_RUN) {
                    val result = arch.executeRoot(arguments, requireNotNull(access), requireNotNull(model).credentials)
                    if (trusted()) result else EtaToolResult("Root permission withdrawn.", isError = true, outcomeUnknown = true)
                } else invokeTool(name, arguments)
            }
        }
        invokeTool(name, arguments)
    }

    fun endScreenSession() {
        screen = null
        trustedScreen = null
    }

    suspend fun refreshAfterHandoff(): String? {
        screen?.invalidate()
        val previous = trustedScreen ?: return null
        val access = runtime.etaDeviceAccess
        if (model?.privacyKey() != previous.owner || !access.granted(previous) || EtaTasks.manualControl || interrupted) return null
        return try {
            val result = screenTool(ANDROID_READ, JSONObject().put("package", previous.pkg), previous)
            result.text.takeUnless { result.isError || interrupted || EtaTasks.manualControl || !access.granted(previous) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            screen?.invalidate()
            null
        }
    }

    private suspend fun screenTool(name: String, args: JSONObject, returning: EtaAppGrant? = null): EtaToolResult {
        if (EtaTasks.manualControl || interrupted) return etaError("The user is controlling Android. Do not retry.")
        if (screenGeneration != EtaTasks.screenGeneration) {
            screen?.invalidate()
            screenGeneration = EtaTasks.screenGeneration
        }
        val chat = model ?: return etaError("No chat.")
        val config = chat.config ?: return etaError("No active account.")
        if (screenSpecs.none { it.name == name }) return etaError("Screen tools are unavailable here.")
        val owner = chat.privacyKey()
        val policy = EtaPrivacy.load(context, owner)
        val project = chat.workspace
        fun authorized() = !interrupted && !EtaTasks.manualControl && screenGeneration == EtaTasks.screenGeneration &&
            owner == chat.privacyKey() && !chat.profileMissing && project == chat.workspace &&
            chat.config?.model == config.model && policy == EtaPrivacy.load(context, owner) &&
            policy.decision(name, args, project) == EtaPrivacyDecision.Confirm
        val detail = args.toString()
        if (!authorized() || detail.length > 4096 || chat.credentials.any { it.hasSecretIn(detail) }) {
            return etaError("Screen permission denied. Do not retry.")
        }
        val session = screen ?: EtaAndroidScreen().also { screen = it }
        val recipient = (config.provider.label + " · " + config.modelLabel).take(140)
            .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
        val label = context.getString(EtaToolCard(name, EtaToolStatus.Running).activityLabel())
        val access = runtime.screenCommands
        return withContext(Dispatchers.Default) {
            access.exclusive { control ->
                val grants = runtime.etaDeviceAccess
                var version = grants.revision
                var trusted: EtaAppGrant? = null
                val remember = config.conversationKey.etaRecipient() != null &&
                    etaMayRememberScreen(name, args.optString("action"), android.os.Build.VERSION.SDK_INT >= 34)
                suspend fun current() = withContext(Dispatchers.Main.immediate) {
                    screen === session && control === ScreenAgent.control && authorized() &&
                        version == grants.revision && trusted?.let(grants::granted) != false
                }
                val result = session.execute(name, args, control, context.packageName, vision, ::current, { trusted != null && (name != ANDROID_ACTION || policy.allowed(ANDROID_READ)) }) { app, operation ->
                    if (!current()) return@execute false
                    val identity = if (remember) grants.identify(owner, app.pkg) else null
                    if (returning != null && (identity != returning || !grants.granted(returning))) return@execute false
                    if (identity != null && grants.granted(identity)) {
                        trusted = identity
                        return@execute current()
                    }
                    if (returning != null || !current()) return@execute false
                    val reply = try {
                        withContext(Dispatchers.Main.immediate) { chat.awaitingWorkspaceDecision(true) }
                        runtime.screenApps.eta(app, "Eta · $recipient\n$label\n$operation".trimEnd(), identity != null)
                    } finally {
                        withContext(NonCancellable + Dispatchers.Main.immediate) { chat.awaitingWorkspaceDecision(false) }
                    }
                    if (reply == ScreenApps.Reply.Allow) return@execute true
                    if (reply != ScreenApps.Reply.Always || identity == null || control == null ||
                        control.locked() || control.foreground()?.pkg != app.pkg || grants.identify(owner, app.pkg) != identity) {
                        return@execute false
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (!current()) return@withContext false
                        grants.remember(identity)
                        version = grants.revision
                        trusted = identity
                        true
                    }
                }
                withContext(Dispatchers.Main.immediate) {
                    if (name == ANDROID_READ || name == ANDROID_IMAGE || name == ANDROID_ACTION) {
                        if (!result.isError) trustedScreen = etaResumeGrant(trustedScreen, name, trusted, policy.allowed(ANDROID_READ))
                        else if (!interrupted && !EtaTasks.manualControl) trustedScreen = null
                    }
                }
                result
            }
        }
    }

    private suspend fun invokeTool(name: String, arguments: JSONObject): EtaToolResult =
        when (name) {
            "home_capture" -> capture(arguments)
            "launcher_state" -> if (arguments.length() == 0) launcherState() else etaError("launcher_state takes no arguments.")
            "arch_install_package" -> install(arguments)
            "arch_list_apps" -> listApps(arguments)
            else -> routed[name]?.execute(name, arguments) ?: etaError("Unknown Eta tool.")
        }

    private suspend fun capture(arguments: JSONObject): EtaToolResult {
        val page = arguments.opt("page") as? Int
        if (target != null || page == null || page <= 0 || !arguments.only("page") ||
            !canPresentWindows() || page != runtime.widgets.activePage || captureDeclined) {
            return etaError("Only a visible chat on the requested active grid can ask for one Home frame.")
        }
        val image = captureHome?.invoke(page)
        if (image == null) {
            captureDeclined = true
            return etaError("Home frame unavailable or declined. Do not retry. Ask for a screenshot if needed.")
        }
        val output = withContext(Dispatchers.Default) { image.etaImageDetails() }
        output.put("page", page).put("image_attached", vision)
        return EtaToolResult(output.toString(), image = image.takeIf { vision })
    }

    private suspend fun launcherState(): EtaToolResult {
        val state = JSONObject()
            .put("launcher", context.packageName)
            .put("selectedTarget", target ?: JSONObject.NULL)
            .put("entry", entry.snapshot(runtime.widgets.layout.screen.key, runtime.widgets.activePage, runtime.themes.current?.title, runtime.linuxRunning, workspace))
            .put("screen", runtime.widgets.layout.screen.key)
            .put("currentPage", runtime.widgets.activePage)
            .put("linuxRunning", runtime.linuxRunning)
            .put("linuxStopped", runtime.linuxStopped)
            .put("archGuest", JSONObject().put("identity", "root").put("home", EtaWorkspace.HOME)
                .put("selectedWorkspace", workspace ?: JSONObject.NULL))
        state.put("home", JSONObject(captureEtaLocalHomeContext(runtime, entry, workspace)))
        return EtaToolResult(state.toString())
    }

    private suspend fun install(args: JSONObject): EtaToolResult {
        val name = args.opt("name") as? String
        val command = if (name != null && args.only("name")) etaPackageInstallCommand(name) else null
        if (command == null) return etaError("Supply one Arch repository package name, such as inkscape.")
        if (!runtime.linuxRunning) return etaError("The launcher's Arch session is not running.")
        return runtime.pacman.lock.withLock {
            currentCoroutineContext().ensureActive()
            if (!runtime.linuxRunning) return@withLock etaError("The launcher's Arch session stopped.")
            val exit = try {
                withContext(Dispatchers.IO) { runtime.proot.run(command) }
            } finally {
                runtime.pacman.revision.intValue++
            }
            when (exit) {
                0 -> EtaToolResult(JSONObject().put("installed", name).toString())
                78 -> etaError("No matching package in the guest's core, extra or alarm repository databases. Check the name and package databases.")
                else -> EtaToolResult("Arch pacman could not confirm installation of $name (exit $exit).", isError = true, outcomeUnknown = true)
            }
        }
    }

    private suspend fun listApps(args: JSONObject): EtaToolResult {
        if (!args.only("query")) return etaError("arch_list_apps accepts only an optional query.")
        val query = if (!args.has("query")) "" else args.opt("query") as? String ?: return etaError("query must be text.")
        if (query.length > 200) return etaError("Use a shorter app name or desktop ID.")
        if (!runtime.linuxRunning) return etaError("The launcher's Arch session is not running.")
        runtime.linuxApps.refresh()
        val matches = runtime.linuxApps.apps.filter { it.name.contains(query, true) || it.id.contains(query, true) }
        val entries = matches.take(60).map { JSONObject().put("id", it.id).put("name", it.name).put("terminal", it.terminal) }
        return EtaToolResult(JSONObject().put("apps", JSONArray(entries)).put("total", matches.size).toString())
    }

    private suspend fun openApp(args: JSONObject, denied: () -> EtaToolResult?): EtaToolResult {
        val id = args.opt("id") as? String
        if (!args.only("id") || id.isNullOrBlank() || id.length > 255) return etaError("Use an exact desktop ID returned by arch_list_apps.")
        if (!runtime.linuxRunning) return etaError("The launcher's Arch session is not running.")
        return etaLaunchApp(canPresentWindows, denied, runtime.linuxApps::refresh) {
            val app = runtime.linuxApps.apps.firstOrNull { it.id == id } ?: return@etaLaunchApp etaError("No installed desktop entry has that ID.")
            if (!runtime.linuxRunning) return@etaLaunchApp etaError("The launcher's Arch session stopped.")
            runtime.launch(app)
            EtaToolResult(JSONObject().put("launchRequested", id).put("name", app.name).toString())
        }
    }

    private fun nativeSpecs(): List<EtaToolSpec> {
        val string = JSONObject().put("type", "string")
        return listOf(
            EtaToolSpec("launcher_state", "Read the current home screen, page, selected target, stock OWL layouts and Linux availability.", parameters()),
            EtaToolSpec("arch_install_package", "Install one explicitly requested package from the launcher's existing Arch repositories using pacman. No AUR, URLs or custom commands.", parameters("name" to string)),
            EtaToolSpec("arch_list_apps", "List installed Linux desktop entries by ID and name; optionally filter by a substring.", parameters("query" to string, required = emptyList())),
            EtaToolSpec("arch_open_app", "Request launch of an installed Linux desktop application by its exact ID from arch_list_apps.", parameters("id" to string)),
        )
    }

    private fun parameters(vararg fields: Pair<String, JSONObject>, required: List<String> = fields.map { it.first }): JSONObject =
        JSONObject().put("type", "object").put("properties", JSONObject(fields.toMap()))
            .put("additionalProperties", false).put("required", JSONArray(required))
}
