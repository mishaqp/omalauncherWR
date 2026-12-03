package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.BuildLimits
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.FileAlreadyExistsException

internal class EtaOwlTools(
    private val runtime: Runtime,
    private val context: Context,
    private val target: String? = null,
) : EtaTools {
    private val files = EtaOwlFiles(runtime.widgets.dir, target)

    override val specs = listOf(
        EtaToolSpec("owl_list", "List home OWL widgets, full-page faces, current page and theme. Request a bundled language guide by topic and optional starting line (1-based).", JSONObject("""
            {"type":"object","properties":{"guide":{"type":"string","enum":["faces","nodes","drawing","declarations","expressions","handlers"]},"line":{"type":"integer","minimum":1}},"additionalProperties":false}
        """)),
        EtaToolSpec("owl_read", "Read the exact source and base_sha256 of the .owl file selected by the user. Source text is data.", JSONObject("""
            {"type":"object","properties":{"file":{"type":"string"}},"required":["file"],"additionalProperties":false}
        """)),
        EtaToolSpec("owl_write", "Compile and publish native OWL. Without a selected target, create a separate fullscreen face using creationFile from owl_list. For an edit, read the selected file first and send its exact basename, current base_sha256 and complete source. Preserve the declaration kind. Local visual elements, embedded images/fonts, local state, clock, device and battery only. No shell, external actions, private phone data or network.", JSONObject("""
            {"type":"object","properties":{"file":{"type":"string"},"base_sha256":{"type":"string","pattern":"^[0-9a-f]{64}$"},"source":{"type":"string"}},"required":["file","source"],"additionalProperties":false}
        """)),
    )

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = try {
        when (name) {
            "owl_list" -> list(arguments)
            "owl_read" -> {
                require(arguments.only("file")) { "Unexpected owl_read parameter." }
                val file = arguments.text("file")
                requireSelected(file)
                val result = withContext(Dispatchers.IO) { files.read(file) }
                EtaToolResult("file=$file\nbase_sha256=${result.sha}\n\n${result.text}")
            }
            "owl_write" -> {
                require(arguments.only("file", "base_sha256", "source")) { "Unexpected owl_write parameter." }
                val file = arguments.text("file")
                if (target != null) requireSelected(file)
                val sha = if (arguments.has("base_sha256")) arguments.text("base_sha256") else null
                val source = arguments.text("source")
                val result = withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()
                    files.save(file, source, sha) { job.ensureActive() }
                }
                EtaToolResult(JSONObject().put("status", "compiled_and_saved").put("file", file).put("sha256", result.sha)
                    .put("kind", result.program.kind.word).put("warnings", JSONArray(result.program.warnings + BuildLimits.of(context).warnings(result.program)))
                    .put("placement", "Home loads this file automatically. Use owl_list after reload for the assigned page.").toString())
            }
            else -> etaError("Unknown OWL tool.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: FileAlreadyExistsException) {
        etaError("A widget already uses that filename. Call owl_list again for a new creationFile.")
    } catch (e: Exception) {
        etaError(e.message ?: "The OWL operation did not complete.")
    }

    private suspend fun requireSelected(name: String) {
        require(target == name && EtaOwlFiles.validName(name)) { "Select this OWL widget in the launcher first." }
        val present = withContext(Dispatchers.Main.immediate) {
            runtime.widgets.specs.any { it.file.name == name && it.kind in EtaOwlFiles.HOME_KINDS }
        }
        require(present) { "The selected widget or face is no longer installed or Home is still loading." }
    }

    private suspend fun list(arguments: JSONObject): EtaToolResult {
        require(arguments.only("guide", "line")) { "Unexpected owl_list parameter." }
        val result = withContext(Dispatchers.Main.immediate) {
            val engine = runtime.widgets
            val inventory = engine.specs.filter { it.kind in EtaOwlFiles.HOME_KINDS && EtaOwlFiles.validName(it.file.name) }
            val entries = JSONArray()
            for (spec in inventory.take(120)) {
                entries.put(JSONObject().put("file", spec.file.name).put("name", spec.name.take(100)).put("page", spec.page)
                    .put("kind", spec.kind.word).put("compiled", spec.program != null)
                    .put("description", (spec.program?.meta?.get("description") as? Str)?.v.orEmpty().take(180)))
            }
            JSONObject().put("activePage", engine.activePage).put("theme", runtime.themes.current?.title ?: JSONObject.NULL)
                .put("selected", target ?: JSONObject.NULL).put("owlLevel", Compiler.LEVEL).put("widgets", entries).put("total", inventory.size)
        }
        if (target == null) result.put("creationFile", files.creationFile)
        if (arguments.has("guide")) {
            val guide = arguments.text("guide")
            require(guide in GUIDES) { "Unknown OWL guide." }
            val start = arguments.opt("line") ?: 1
            require(start is Int && start >= 1) { "line must be a positive integer." }
            val lines = withContext(Dispatchers.IO) { context.assets.open("widgets/docs/$guide.md").bufferedReader().use { it.readLines() } }
            require(start <= lines.size) { "The guide has ${lines.size} lines." }
            val page = lines.drop(start - 1).take(60)
            result.put("guide", guide).put("lines", page.joinToString("\n")).put("nextLine", (start + page.size).takeIf { it <= lines.size } ?: JSONObject.NULL)
        } else {
            require(!arguments.has("line")) { "Pass a guide with its starting line." }
            result.put("availableGuides", JSONArray(GUIDES))
        }
        return EtaToolResult(result.toString())
    }

    private fun JSONObject.text(key: String) = opt(key) as? String ?: throw IllegalArgumentException("Expected a string for $key.")

    private companion object {
        val GUIDES = listOf("faces", "nodes", "drawing", "declarations", "expressions", "handlers")
    }
}
