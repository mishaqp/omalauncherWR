package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.linux.run
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class LauncherEtaTools(
    private val runtime: Runtime,
    private val context: Context,
    entry: EtaLaunchContext = EtaLaunchContext.Settings,
    private val canPresentWindows: () -> Boolean = { true },
) : EtaTools {
    private var entry = entry
    private val target get() = entry.target
    private var workspace: String? = null
    private val owl = EtaOwlTools(runtime, context, target)
    private val arch = EtaArchTools(runtime) { workspace }
    private val modules = listOf(owl, EtaKwgtTools(runtime, target), arch, EtaAndroidAppTools(runtime, context))
    private val routed = modules.flatMap { module -> module.specs.map { it.name to module } }.toMap()
    override val specs = nativeSpecs() + modules.flatMap(EtaTools::specs)

    suspend fun checkWorkspace(path: String): EtaWorkspaceCheck = arch.checkWorkspace(path)

    fun prepare(value: EtaLaunchContext, prompt: String, selectedWorkspace: String?) {
        require(value.target == target)
        entry = value
        workspace = selectedWorkspace
        owl.usePrompt(prompt)
    }

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = withContext(Dispatchers.Main.immediate) {
        if ((name == "android_open_app" || name == "arch_open_app") && !canPresentWindows()) {
            return@withContext etaError("Eta is in the background. Reopen this chat before opening an app window.")
        }
        when (name) {
            "launcher_state" -> if (arguments.length() == 0) launcherState() else etaError("launcher_state takes no arguments.")
            "kwgt_layout" -> {
                val screen = runtime.widgets.layout.screen
                etaMoveKwgt(arguments, target) { command ->
                    if (screen != runtime.widgets.layout.screen) Answer.Error("the active home screen changed; check launcher_state again")
                    else runtime.kwgt.handle(command)
                }
            }
            "arch_install_package" -> install(arguments)
            "arch_list_apps" -> listApps(arguments)
            "arch_open_app" -> openApp(arguments)
            else -> routed[name]?.execute(name, arguments) ?: etaError("Unknown Eta tool.")
        }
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
        val pages = runtime.kwgt.handle(listOf("pages"))
        if (pages is Answer.Ok) state.put("home", JSONObject(pages.etaResult().text))
        else state.put("homeUnavailable", pages.text)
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
                else -> etaError("Arch pacman could not confirm installation of $name (exit $exit).")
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

    private suspend fun openApp(args: JSONObject): EtaToolResult {
        val id = args.opt("id") as? String
        if (!args.only("id") || id.isNullOrBlank() || id.length > 255) return etaError("Use an exact desktop ID returned by arch_list_apps.")
        if (!runtime.linuxRunning) return etaError("The launcher's Arch session is not running.")
        runtime.linuxApps.refresh()
        val app = runtime.linuxApps.apps.firstOrNull { it.id == id } ?: return etaError("No installed desktop entry has that ID.")
        currentCoroutineContext().ensureActive()
        if (!runtime.linuxRunning) return etaError("The launcher's Arch session stopped.")
        runtime.launch(app)
        return EtaToolResult(JSONObject().put("launchRequested", id).put("name", app.name).toString())
    }

    private fun nativeSpecs(): List<EtaToolSpec> {
        val integer = JSONObject().put("type", "integer")
        val string = JSONObject().put("type", "string")
        val grid = parameters("columns" to integer, "rows" to integer, "x" to integer, "y" to integer)
        val frame = parameters("width" to string, "height" to string, "left" to string, "top" to string)
        return listOf(
            EtaToolSpec("launcher_state", "Read the current home screen, page, selected target, native KWGT IDs, layouts and guest state.", parameters()),
            EtaToolSpec("kwgt_layout", "Move or resize one existing KWGT on its page. Supply its exact ID and either grid (zero-based x/y, columns/rows) or frame (width/height in dp or %, left/top anchors on a face). Read current dimensions first and preserve them for moves.",
                parameters("id" to integer, "grid" to grid, "frame" to frame, required = listOf("id"))),
            EtaToolSpec("arch_install_package", "Install one explicitly requested package from the launcher's existing Arch repositories using pacman. No AUR, URLs or custom commands.", parameters("name" to string)),
            EtaToolSpec("arch_list_apps", "List installed Linux desktop entries by ID and name; optionally filter by a substring.", parameters("query" to string, required = emptyList())),
            EtaToolSpec("arch_open_app", "Request launch of an installed Linux desktop application by its exact ID from arch_list_apps.", parameters("id" to string)),
        )
    }

    private fun parameters(vararg fields: Pair<String, JSONObject>, required: List<String> = fields.map { it.first }): JSONObject =
        JSONObject().put("type", "object").put("properties", JSONObject(fields.toMap()))
            .put("additionalProperties", false).put("required", JSONArray(required))
}
