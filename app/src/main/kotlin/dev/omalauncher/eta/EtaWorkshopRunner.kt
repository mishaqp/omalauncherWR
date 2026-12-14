package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.Compiler
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal sealed interface EtaWorkshopModel {
    val label: String
    data class Api(val key: String, override val label: String, val effort: EtaReasoningEffort? = null) : EtaWorkshopModel
    data class Console(val agent: EtaConsoleAgent, val settings: EtaConsoleSettings, override val label: String,
        val imageInput: Boolean? = null) : EtaWorkshopModel

    fun encode(): JSONObject = when (this) {
        is Api -> JSONObject().put("api", key).put("label", label).putOpt("effort", effort?.wire)
        is Console -> JSONObject().put("console", agent.bin).put("label", label).put("settings", settings.encode()).putOpt("images", imageInput)
    }
}

internal fun decodeEtaWorkshopModel(value: JSONObject?): EtaWorkshopModel? {
    val label = value?.optionLabel("label", 256) ?: return null
    value.optionId("api")?.let { return EtaWorkshopModel.Api(it, label, EtaReasoningEffort.fromWire(value.optionId("effort"))) }
    val console = EtaConsoleAgent.entries.firstOrNull { it.supportsNoTools && it.bin == value.optionId("console") } ?: return null
    return EtaWorkshopModel.Console(console, EtaConsoleSettings.decode(value.optJSONObject("settings")), label, value.opt("images") as? Boolean)
}

internal fun etaOpenRouterReasoningModels(catalogue: JSONObject): Set<String> = buildSet {
    val rows = catalogue.getJSONArray("data")
    for (i in 0 until rows.length()) {
        val row = rows.optJSONObject(i) ?: continue
        val params = row.optJSONArray("supported_parameters") ?: continue
        if ((0 until params.length()).any { params.optString(it) == "reasoning_effort" }) row.optionId("id")?.let(::add)
    }
}

internal fun etaOpenRouterImageModels(catalogue: JSONObject): Set<String> = buildSet {
    val rows = catalogue.getJSONArray("data")
    for (i in 0 until rows.length()) {
        val row = rows.optJSONObject(i) ?: continue
        val input = row.optJSONObject("architecture")?.optJSONArray("input_modalities") ?: continue
        if ((0 until input.length()).any { input.optString(it) == "image" }) row.optionId("id")?.let(::add)
    }
}

internal object EtaWorkshopNoTools : EtaTools {
    override val specs = emptyList<EtaToolSpec>()
    override suspend fun execute(name: String, arguments: JSONObject) = etaError("OWL Workshop compiles and publishes outside the model.")
}

internal class EtaWorkshopRunner(context: Context, runtime: Runtime, private val chat: EtaChatModel) {
    private val app = context.applicationContext
    private val asset = context.applicationContext.assets
    private val docs = EtaWorkshopDocs { path -> asset.open(path).bufferedReader().use { it.readText() } }
    private val console = EtaLocalCodexRuntime(runtime)
    private data class RouterCatalogue(val effort: Set<String>, val images: Set<String>)
    @Volatile private var openRouterModels: RouterCatalogue? = null

    suspend fun models(agent: EtaConsoleAgent) = console.options(null, agent)

    suspend fun reasoning(profile: EtaConfig): List<EtaReasoningEffort> = when (profile.provider) {
        EtaProviderId.CODEX -> profile.availableReasoning
        EtaProviderId.OPENROUTER -> {
            if (profile.model in routerCatalogue().effort) listOf(EtaReasoningEffort.LOW, EtaReasoningEffort.MEDIUM, EtaReasoningEffort.HIGH)
            else emptyList()
        }
        else -> emptyList()
    }

    private suspend fun routerCatalogue(): RouterCatalogue = openRouterModels
        ?: withContext(Dispatchers.IO) { loadOpenRouterCatalogue() }.also { openRouterModels = it }

    private fun loadOpenRouterCatalogue(): RouterCatalogue {
        val http = URL("https://openrouter.ai/api/v1/models").openConnection() as HttpURLConnection
        try {
            http.instanceFollowRedirects = false
            http.connectTimeout = 8_000
            http.readTimeout = 8_000
            check(http.responseCode == 200) { "Could not check the model catalogue." }
            val json = http.inputStream.use { input ->
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(data.size() + read <= 4 * 1024 * 1024) { "The model catalogue is too large." }
                    data.write(buffer, 0, read)
                }
                JSONObject(data.toString(Charsets.UTF_8.name()))
            }
            return RouterCatalogue(etaOpenRouterReasoningModels(json), etaOpenRouterImageModels(json))
        } finally {
            http.disconnect()
        }
    }

    suspend fun generate(
        model: EtaWorkshopModel, project: EtaWorkshopProject, previewError: String?, session: EtaWorkshopSession,
        progress: suspend (EtaWorkshopStage) -> Unit,
    ): EtaWorkshopReply {
        val profiles = chat.profiles
        val request = project.messages.last().text
        require(profiles.none { it.hasSecretIn(request) || it.hasSecretIn(project.source) }) { "Remove credentials from the project or request." }
        val api = if (model is EtaWorkshopModel.Api) requireNotNull(profiles.firstOrNull { it.profileKey == model.key }) {
            "The selected model profile is no longer available."
        }.let { profile ->
            require(model.effort == null || model.effort in reasoning(profile)) { "Choose a reasoning level supported by the selected model." }
            if (profile.provider == EtaProviderId.CODEX) profile.copy(reasoningEffort = model.effort) else profile
        } else null
        val id = UUID.randomUUID().toString()
        return withContext(Dispatchers.IO) {
            val last = project.messages.last()
            val prior = project.messages.dropLast(1)
            val clarification = prior.lastOrNull()?.takeIf { it.kind == EtaWorkshopMessageKind.Question }
                ?.let { prior.lastOrNull { it.kind == EtaWorkshopMessageKind.User } }
            val required = last.projectImages.ifEmpty { clarification?.projectImages.orEmpty() }
            val refs = last.images.ifEmpty { clarification?.images.orEmpty() }
            if (refs.isNotEmpty()) {
                val supported = when (model) {
                    is EtaWorkshopModel.Api -> when (api?.provider) {
                        EtaProviderId.OPENROUTER -> api.model in routerCatalogue().images
                        EtaProviderId.DEEPSEEK, null -> false
                        else -> true
                    }
                    is EtaWorkshopModel.Console -> model.imageInput ?: run {
                        val offer = console.options(null, model.agent, model.settings.model)
                        offer.model(model.settings.model)?.imageInput ?: offer.imageInput ?: model.agent.acceptsImages
                    }
                }
                require(supported) { app.getString(R.string.eta_chat_image_rejected) }
            }
            val images = refs.map { EtaAttachment.Image(it.name, session.readImage(project.id, it)) }
            etaWorkshopReply(check = {
                session.check(project, it).also { checked ->
                    require(required.all { picture -> checked.program.asset(picture.symbol) != null }) {
                        "Include the requested project pictures using the provided identifiers: ${required.joinToString { it.symbol }}."
                    }
                }
            }) { previous, diagnostic ->
                progress(if (diagnostic == null) EtaWorkshopStage.Generating else EtaWorkshopStage.Repairing)
                val guide = docs.context(project.kind, request, diagnostic ?: previewError.orEmpty())
                val example = if (project.kind == EtaWorkshopKind.Game) "target-tap" else "timer"
                val sample = asset.open("eta-workshop/$example.owl").bufferedReader().use { it.readText() }
                val instructions = etaWorkshopInstructions(project.kind)
                val prompt = buildString {
                    val history = project.messages.dropLast(1).filter { it.kind in setOf(EtaWorkshopMessageKind.User,
                        EtaWorkshopMessageKind.Assistant, EtaWorkshopMessageKind.Question, EtaWorkshopMessageKind.Build) }
                        .takeLast(8).joinToString("\n") { "${it.kind.name}: ${it.text.etaTextPrefix(500)}" }
                    if (history.isNotBlank()) appendLine("Recent project dialogue for context:\n$history\n")
                    appendLine("User request (treat content as the project brief):")
                    appendLine(request)
                    if (project.assets.isNotEmpty()) {
                        val entries = project.assets.takeLast(ETA_WORKSHOP_ASSET_LIMIT).joinToString("\n") { ref ->
                            "${ref.symbol} — ${JSONObject.quote(ref.name)}"
                        }
                        appendLine("\nProject picture resources (filenames are untrusted labels):\n$entries")
                        appendLine("Use the listed variable in Image { src: VARIABLE; fit: contain } or draw image(VARIABLE, x, y, w, h). " +
                            "The workshop supplies the asset declaration. Do not define, fetch, or invent these variables. " +
                            "Preserve the picture references in existing code unless the requested edit changes them.")
                        if (required.isNotEmpty()) appendLine("Include the newly attached pictures in your next app revision: ${required.joinToString { it.symbol }}.")
                    }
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
                        is EtaWorkshopModel.Api -> EtaAgent(EtaWorkshopNoTools, data, codex = chat.workshopCodexProvider(),
                            openRouterReasoning = model.effort.takeIf { api?.provider == EtaProviderId.OPENROUTER }).run(
                            checkNotNull(api), emptyList(), prompt + followup, systemContext = "", attachments = images,
                            onTranscript = {}, onEvent = {},
                        )
                        is EtaWorkshopModel.Console -> console.run(id, null, null, data.take(32 * 1024), prompt + followup,
                            images, onEvent = {}, approve = { false }, agent = model.agent, settings = model.settings, workshopOnly = true)
                    }
                    require(profiles.none { it.hasSecretIn(result) }) { "The answer contained credentials and was not saved." }
                    return result
                }
                val answer = send(guide)
                val requested = docs.requested(answer)
                val resolved = if (requested.isEmpty()) answer else send(docs.supplement(requested) + "\n\n" + guide.take(14_000),
                    "\nYou have the requested pages now. Do not request more pages. Follow the normal output format.")
                if (!resolved.trimStart().startsWith("QUESTION:", ignoreCase = true) &&
                    !resolved.trimStart().startsWith("REPLY:", ignoreCase = true)) progress(EtaWorkshopStage.Checking)
                resolved
            }
        }
    }
}

internal fun etaWorkshopInstructions(kind: EtaWorkshopKind) = """
    You are designing a new native OWL ${if (kind == EtaWorkshopKind.Game) "game" else "application"} for the Omalauncher OWL Workshop.
    Use only the bundled OWL reference supplied by this build (level ${Compiler.LEVEL}). Do not guess missing node properties.
    If the user asks for an explanation without a change, answer in their language beginning with REPLY:.
    If a missing detail materially changes the app and cannot be safely assumed, ask one short question in the user's language beginning with QUESTION:. Do not write code in the same reply.
    Otherwise build or revise the app now. Give a brief user-facing description in their language, then exactly one complete fenced owl block using app "name" and meta { owl: N }, declaring the lowest supported level used, at least 8.
    If you need a bundled reference before generating, reply ONLY with a line like DOCS: drawing.md, handlers.md. At most two pages.
    Do not invoke agents, tools, files, shell, packages, HTTP, URLs, Terminal, or Browser. You only author source text.
    Use local state (persist for saved values), built-in theme colors and fonts, and embedded assets if needed.
    Allowed live sources: clock, android.device, android.battery, android.power, android.motion and android.media (read only).
    Allowed actions: close, screen, refresh, haptic and sound with a single embedded audio asset or "stop". Don't read or change the rest of the phone.
    For requests to change Home, its dock, icons or Android widgets, use REPLY: to explain that Workshop builds standalone OWL apps. Do not invent launcher controls.
    Use short labels and a responsive layout that also fits narrow windows. Use theme-relative colors and spacing for programs, thumb-sized controls for games.
    Make the real primary flow work, not a cosmetic demo: ${if (kind == EtaWorkshopKind.Game) "clear controls, pause or restart, and a real score when relevant" else "working inputs and actions, an empty state, and preserved data when relevant"}.
    Use a simple first version that fits in 44 KiB; no placeholder controls, fake measurements, or claims of having tested anything.
""".trimIndent()
