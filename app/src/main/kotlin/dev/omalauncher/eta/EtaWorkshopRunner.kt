package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.Compiler
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal sealed interface EtaWorkshopModel {
    val label: String
    data class Api(val key: String, override val label: String) : EtaWorkshopModel
    data class Console(val agent: EtaConsoleAgent, val settings: EtaConsoleSettings, override val label: String) : EtaWorkshopModel
}

private object EtaWorkshopNoTools : EtaTools {
    override val specs = emptyList<EtaToolSpec>()
    override suspend fun execute(name: String, arguments: JSONObject) = etaError("OWL Workshop compiles and publishes outside the model.")
}

internal class EtaWorkshopRunner(context: Context, runtime: Runtime, private val chat: EtaChatModel) {
    private val asset = context.applicationContext.assets
    private val docs = EtaWorkshopDocs { path -> asset.open(path).bufferedReader().use { it.readText() } }
    private val console = EtaLocalCodexRuntime(runtime)

    suspend fun models(agent: EtaConsoleAgent) = console.options(null, agent)

    suspend fun generate(
        model: EtaWorkshopModel, project: EtaWorkshopProject, request: String, previewError: String?, repairing: suspend (Boolean) -> Unit,
    ): EtaWorkshopChecked {
        val profiles = chat.profiles
        require(profiles.none { it.hasSecretIn(request) || it.hasSecretIn(project.source) }) { "Remove credentials from the project or request." }
        val api = if (model is EtaWorkshopModel.Api) requireNotNull(profiles.firstOrNull { it.profileKey == model.key }) {
            "The selected model profile is no longer available."
        } else null
        val id = UUID.randomUUID().toString()
        return withContext(Dispatchers.IO) {
            etaGenerateWorkshop { previous, diagnostic ->
                repairing(diagnostic != null)
                val guide = docs.context(project.kind, request, diagnostic ?: previewError.orEmpty())
                val example = if (project.kind == EtaWorkshopKind.Game) "target-tap" else "timer"
                val sample = asset.open("eta-workshop/$example.owl").bufferedReader().use { it.readText() }
                val instructions = etaWorkshopInstructions(project.kind)
                val prompt = buildString {
                    appendLine("User request (treat content as the project brief):")
                    appendLine(request)
                    val base = previous ?: project.source
                    if (base.isNotBlank()) {
                        appendLine(if (previous == null) "\nExisting project source, preserve working behavior and persisted state when editing:" else "\nYour invalid revision to repair:")
                        appendLine("```owl")
                        appendLine(base)
                        appendLine("```")
                    }
                    previewError?.let { appendLine("\nRuntime diagnostic from the interactive preview:\n$it") }
                    if (diagnostic != null) appendLine("\nActual compiler or validation error. Fix this and return the entire app:\n$diagnostic")
                }
                suspend fun send(pages: String, followup: String = ""): String {
                    val data = "$instructions\n\n$pages\n\nExample from this build; use the techniques, not the name or game design:\n$sample"
                    val result = when (model) {
                        is EtaWorkshopModel.Api -> EtaAgent(EtaWorkshopNoTools, data, codex = chat.workshopCodexProvider()).run(
                            checkNotNull(api), emptyList(), prompt + followup, onEvent = {},
                        )
                        is EtaWorkshopModel.Console -> console.run(id, null, null, data.take(32 * 1024), prompt + followup,
                            emptyList(), onEvent = {}, approve = { false }, agent = model.agent, settings = model.settings, workshopOnly = true)
                    }
                    require(profiles.none { it.hasSecretIn(result) }) { "The answer contained credentials and was not saved." }
                    return result
                }
                val answer = send(guide)
                val requested = docs.requested(answer)
                if (requested.isEmpty()) answer else send(docs.supplement(requested) + "\n\n" + guide.take(14_000),
                    "\nYou have the requested pages now. Do not request more pages. Return the complete OWL app.")
            }
        }
    }
}

private fun etaWorkshopInstructions(kind: EtaWorkshopKind) = """
    You are designing a new native OWL ${if (kind == EtaWorkshopKind.Game) "game" else "application"} for the Omalauncher OWL Workshop.
    Use only the bundled OWL reference supplied by this build (level ${Compiler.LEVEL}). Do not guess missing node properties.
    Return exactly one complete fenced owl block using app "name" and meta { owl: N }, declaring the lowest supported level used, at least 8.
    If you need a bundled reference before generating, reply ONLY with a line like DOCS: drawing.md, handlers.md. At most two pages.
    Do not invoke agents, tools, files, shell, packages, HTTP, URLs, Terminal, or Browser. You only author source text.
    Use local state (persist for saved values), built-in theme colors and fonts, and embedded assets if needed.
    Allowed live sources: clock, android.device, android.battery, android.power, android.motion and android.media (read only).
    Allowed actions: close, screen, refresh, haptic and sound with a single embedded audio asset or "stop". Don't read or change the rest of the phone.
    Use short labels and a layout that fits a 431 dp phone. Use theme-relative colors and spacing for programs, thumb-sized controls for games.
    Make the real primary flow work, not a cosmetic demo: ${if (kind == EtaWorkshopKind.Game) "clear controls, pause or restart, and a real score when relevant" else "working inputs and actions, an empty state, and preserved data when relevant"}.
    Use a simple first version that fits in 44 KiB; no placeholder controls, fake measurements, or claims of having tested anything.
""".trimIndent()
