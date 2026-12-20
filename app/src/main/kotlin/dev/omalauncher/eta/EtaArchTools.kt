package dev.omalauncher.eta

import dev.omalauncher.Runtime
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal class EtaArchTools(
    private val executor: EtaExecutor,
    private val packageLock: Mutex = Mutex(),
    private val workspace: () -> String? = { null },
) : EtaTools {
    override val executionWorkspace get() = workspace()

    constructor(runtime: Runtime, workspace: () -> String? = { null }) :
        this(runtime.etaExecutor, runtime.pacman.lock, workspace)

    constructor(
        running: () -> Boolean, start: (String) -> Process, stop: (Process) -> Unit,
        packageLock: Mutex = Mutex(), workspace: () -> String? = { null },
    ) : this(EtaExecutor(running, start, stop), packageLock, workspace)

    private data class FilePage(val cwd: String?, val path: String, val offset: Int)
    @Volatile private var reads = EtaFileReadCache<FilePage>()

    fun beginRequest() {
        reads = EtaFileReadCache()
    }

    override val specs = listOf(
        spec("arch_run", "Run a requested local development command in the existing Arch guest. Returns stdout, stderr, exitCode, truncation and timedOut. Truncated streams include their beginning and end separated by an ellipsis, plus total byte counts. Defaults to the selected Arch folder or guest home. Optional cwd can be absolute or relative to a selected folder. Use arch_install_package for package installs. Never search for or return credentials.", listOf("command"), "command", "cwd", "timeoutSeconds"),
        spec("arch_read_file", "Read a named UTF-8 project file in Arch, up to 1 MiB. Returns sha256, stdout and truncation. Unchanged pages may omit stdout unless forceRead=true. Use offsetBytes to continue a long file. Relative file paths start at cwd, the selected Arch folder or guest home. Absolute paths are accepted.", listOf("path"), "path", "cwd", "offsetBytes", "forceRead"),
        spec("arch_read_files", "Prefer this for 2–6 independent UTF-8 project files in Arch (up to 1 MiB each). One guest call shares 8 KiB across paths. Same cwd and forceRead as arch_read_file. Check files[] for ok, stdout, sha256 and nextOffsetBytes. Before editing, read remaining pages via arch_read_file with offsetBytes. Never request credentials.", listOf("paths"), "paths", "cwd", "forceRead"),
        spec("arch_write_file", "Create a named UTF-8 project file or replace it atomically, accepting up to 48 KiB. For an existing file pass base_sha256 from arch_read_file or arch_read_files. Relative file paths start at cwd, the selected Arch folder or guest home. Parent directory must exist. Verify the returned sha256 and verified flag before proceeding.", listOf("path", "text"), "path", "text", "cwd", "base_sha256"),
        spec("arch_search_files", "Search for literal text in the selected Arch folder. Supply cwd when no folder is selected, or to search a different directory. Returns matching file names, lines and stdout truncation. Skips hidden entries, dependencies and files over 1 MiB.", listOf("query"), "cwd", "query"),
    )

    val rootSpec by lazy {
        specs.single { it.name == "arch_run" }.copy(name = ANDROID_ROOT_RUN,
            description = "Run a requested Android administration command with KernelSU root in the same Arch chroot as the console agents. " +
                "Use /system/bin for Android commands. Defaults to the selected Arch directory or guest home. " +
                "Use arch_run for ordinary work. Never use root to bypass tool refusals or screen permissions, or to obtain credentials. Verify effects before repeating any command.")
    }

    override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = execute(name, arguments, null)

    suspend fun executeRoot(arguments: JSONObject, permit: EtaRootPermit, credentials: List<EtaConfig>): EtaToolResult {
        val result = execute("arch_run", arguments, permit)
        val output = runCatching { JSONObject(result.text) }.getOrNull() ?: return result
        for (stream in listOf("stdout", "stderr")) {
            val text = output.optString(stream)
            output.put(stream, credentials.fold(text) { value, config -> config.redact(value) })
        }
        return result.copy(text = output.put("executor", ANDROID_ROOT_RUN).toString())
    }

    private suspend fun execute(name: String, arguments: JSONObject, permit: EtaRootPermit?): EtaToolResult {
        return try {
            val cache = reads
            if (name == "arch_read_files") return readFiles(arguments, cache)
            val forceRead = name == "arch_read_file" && arguments.forceRead()
            val command = command(name, arguments)
            val requested = if (arguments.has("cwd")) arguments.string("cwd", EtaWorkspace.MAX_BYTES) else null
            val absoluteFile = name in setOf("arch_read_file", "arch_write_file") && arguments.getString("path").startsWith('/')
            val cwd = if (absoluteFile && requested == null) null else EtaWorkspace.cwd(workspace(), requested)
            require(name != "arch_search_files" || cwd != null) { "Select an Arch folder or supply cwd for the search." }
            val script = cwd?.let { enter(it) + command } ?: command
            val timeout = when {
                name != "arch_run" -> 30
                !arguments.has("timeoutSeconds") -> null
                else -> arguments.integer("timeoutSeconds", 0, 1..Int.MAX_VALUE)
            }
            if (!executor.running()) return etaError("The launcher's Arch session is not running.")
            val answer = when (name) {
                "arch_run" -> packageLock.withLock { invoke(script, timeout, permit = permit, command = permit == null) }
                "arch_read_file", "arch_write_file" -> fileLock.withLock { invoke(script, timeout) }
                else -> invoke(script, timeout)
            }
            val ok = answer.optInt("exitCode", -1) == 0 && !answer.getBoolean("timedOut")
            if (ok && name == "arch_write_file") {
                val observed = answer.getString("stdout").trim()
                val expected = sha256Hex(arguments.getString("text").toByteArray())
                val verified = observed == expected
                answer.put("verified", verified).put("stdout", "").put("stdoutBytes", 0)
                if (observed.matches(digest)) answer.put("sha256", observed)
                return EtaToolResult(answer.toString(), isError = !verified, outcomeUnknown = !verified)
            }
            if (ok && name == "arch_read_file") {
                val out = answer.getString("stdout")
                val hash = out.substringBefore('\n')
                require(hash.matches(digest)) { "Arch returned an invalid file digest." }
                val count = answer.getInt("stdoutBytes") - (hash.length + 1)
                answer.put("sha256", hash).put("stdout", out.substringAfter('\n')).put("stdoutBytes", count)
                val page = FilePage(cwd, arguments.getString("path"), arguments.optInt("offsetBytes"))
                val receipt = readReceipt(page, answer, cache, forceRead) ?: answer.toString()
                return EtaToolResult(receipt, projectReads = listOfNotNull(etaProjectRead(cwd, arguments.getString("path"), hash)))
            }
            EtaToolResult(answer.toString(), isError = !ok,
                outcomeUnknown = answer.getBoolean("timedOut") || permit != null && answer.optInt("exitCode") == 74)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            etaError(e.message ?: "Invalid Arch arguments.")
        } catch (e: IOException) {
            EtaToolResult("Could not run the Arch command: ${e.message ?: "guest I/O failed"}", isError = true,
                outcomeUnknown = name == "arch_run" || name == "arch_write_file")
        }
    }

    private fun readReceipt(page: FilePage, answer: JSONObject, cache: EtaFileReadCache<FilePage>, force: Boolean): String? {
        if (answer.getBoolean("stdoutTruncated")) answer.put("nextOffsetBytes", page.offset + answer.getInt("stdoutBytes"))
        val full = answer.toString()
        if (!cache.unchanged(page, full, force)) return full
        answer.remove("stdout")
        answer.put("stdoutBytes", 0).put("offsetBytes", page.offset)
            .put("unchanged", true).put("note", EtaFileReadCache.REUSE)
        return null
    }

    private suspend fun readFiles(args: JSONObject, cache: EtaFileReadCache<FilePage>): EtaToolResult {
        require(args.only("paths", "cwd", "forceRead")) { "Unexpected arch_read_files argument." }
        val names = args.optJSONArray("paths")
        require(names != null && names.length() in 2..MAX_READS) { "Supply 2 to $MAX_READS project file paths." }
        val paths = (0 until names.length()).map { filePath(names.opt(it)) }
        require(paths.distinct().size == paths.size) { "Supply each project path once." }
        val force = args.forceRead()
        val requested = if (args.has("cwd")) args.string("cwd", EtaWorkspace.MAX_BYTES) else null
        val cwd = if (requested == null && paths.all { it.startsWith('/') }) null else EtaWorkspace.cwd(workspace(), requested)
        val limit = STDOUT_LIMIT / paths.size
        val command = """
            for file do
                [ "${'$'}file" != - ] || file=./-
                [ -f "${'$'}file" ] && [ ! -L "${'$'}file" ] || { echo missing; continue; }
                stamp=$(stat -c '%s %d:%i:%f:%y:%z' -- "${'$'}file") || { echo failed; continue; }
                bytes=${'$'}{stamp%% *}
                [ "${'$'}bytes" -le $MAX_FILE ] || { echo large; continue; }
                sum=-
                if [ "${'$'}bytes" -gt $limit ]; then
                    iconv -f UTF-8 -t UTF-16LE < "${'$'}file" >/dev/null || { echo encoding; continue; }
                    sum=$(sha256sum < "${'$'}file") || { echo failed; continue; }
                fi
                page=$(head -c $limit < "${'$'}file" | base64 -w0) || { echo failed; continue; }
                after=$(stat -c '%s %d:%i:%f:%y:%z' -- "${'$'}file") || { echo failed; continue; }
                [ "${'$'}stamp" = "${'$'}after" ] && [ ! -L "${'$'}file" ] || { echo changed; continue; }
                printf '%s %s %s\n' "${'$'}bytes" "${'$'}{sum%% *}" "${'$'}page"
            done
        """.trimIndent()
        val script = cwd?.let(::enter).orEmpty() + "exec /bin/bash -o pipefail -c ${shellQuote(command)} _ " +
            paths.joinToString(" ", transform = ::shellQuote)
        if (!executor.running()) return etaError("The launcher's Arch session is not running.")
        val batch = fileLock.withLock { invoke(script, 30, stdoutLimit = 2 * STDOUT_LIMIT) }
        if (batch.optInt("exitCode", -1) != 0 || batch.getBoolean("timedOut") || batch.getBoolean("stdoutTruncated")) {
            return EtaToolResult(batch.put("stdout", "").put("stdoutBytes", 0).toString(), isError = true)
        }
        val frames = batch.getString("stdout").removeSuffix("\n").split('\n')
        require(frames.size == paths.size) { "Incomplete Arch file response." }
        val rows = frames.map { decodePage(it, limit) }
        for ((i, answer) in rows.withIndex()) {
            if (answer.has("sha256")) {
                val path = paths[i]
                val folder = cwd.takeUnless { requested == null && path.startsWith('/') }
                readReceipt(FilePage(folder, path, 0), answer, cache, force)
            }
            answer.put("path", paths[i]).put("ok", !answer.has("error"))
        }
        val inputs = rows.mapNotNull { row ->
            etaProjectRead(cwd, row.getString("path"), row.opt("sha256") as? String)
        }
        return EtaToolResult(JSONObject().put("files", JSONArray(rows)).toString(), isError = rows.any { it.has("error") },
            projectReads = inputs)
    }

    private fun decodePage(frame: String, limit: Int): JSONObject {
        fun failure(message: String) = JSONObject().put("error", message)
        if (frame == "missing") return failure("Expected a regular project file.")
        if (frame == "large") return failure("File exceeds 1 MiB.")
        if (frame == "failed") return failure("Could not read the file.")
        if (frame == "changed") return failure("File changed during the read.")
        if (frame == "encoding") return failure("Expected a UTF-8 project file.")
        val fields = frame.split(' ', limit = 3)
        val size = fields[0].toIntOrNull()
        require(fields.size == 3 && size != null && size in 0..MAX_FILE) { "Invalid Arch file response." }
        val bytes = Base64.getDecoder().decode(fields[2])
        if (bytes.size != minOf(size, limit)) return failure("File changed during the read.")
        val truncated = size > limit
        val hash = if (truncated) fields[1] else sha256Hex(bytes)
        require(hash.matches(digest)) { "Arch returned an invalid file digest." }
        val (text, count) = try {
            decodeBytes(bytes, truncated, CodingErrorAction.REPORT)
        } catch (_: java.nio.charset.CharacterCodingException) {
            return failure("Expected a UTF-8 project file.")
        }
        return JSONObject().put("exitCode", 0).put("timedOut", false)
            .put("stdout", text).put("stdoutBytes", count).put("stdoutTruncated", truncated)
            .put("stderr", "").put("stderrTruncated", false).put("sha256", hash)
    }

    private fun filePath(value: Any?): String {
        require(value is String && value.length in 1..1024 && value.none(Char::isISOControl) &&
            Charsets.UTF_8.newEncoder().canEncode(value) && value.toByteArray().size <= 1024) {
            "Supply a UTF-8 project file path up to 1024 bytes without control characters."
        }
        return value
    }

    suspend fun checkWorkspace(path: String): EtaWorkspaceCheck {
        if (!EtaWorkspace.valid(path)) return EtaWorkspaceCheck.Invalid
        if (!executor.running()) return EtaWorkspaceCheck.Unavailable
        return try {
            when (invoke(enter(path), 5).optInt("exitCode", -1)) {
                0 -> EtaWorkspaceCheck.Ready
                72 -> EtaWorkspaceCheck.Missing
                else -> EtaWorkspaceCheck.Unavailable
            }
        } catch (_: IOException) {
            EtaWorkspaceCheck.Unavailable
        }
    }

    private fun enter(path: String) = "cd ${shellQuote(path)} || exit 72\n"

    private fun command(name: String, args: JSONObject): String {
        if (name == "arch_run") {
            require(args.only("command", "cwd", "timeoutSeconds")) { "Unexpected arch_run argument." }
            return args.string("command", 16 * 1024).also { require(it.isNotBlank()) { "Supply a shell command." } }
        }
        if (name == "arch_search_files") {
            require(args.only("query", "cwd")) { "Supply a literal query and optional project cwd." }
            val query = args.string("query", 256)
            require(query.none(Char::isISOControl)) { "Supply one line of search text." }
            return """find . -mindepth 1 \( -name '.*' -o -name node_modules -o -name __pycache__ \) -prune -o -type f -size -1048577c -exec /bin/sh -c 'grep -IFnH -- "$@" ; result=$?; [ "${'$'}result" -le 1 ]' _ ${shellQuote(query)} {} +"""
        }
        require(name == "arch_read_file" || name == "arch_write_file") { "Unknown Arch tool." }
        val path = filePath(args.opt("path"))
        val file = "file=${shellQuote(path)}\n"
        if (name == "arch_read_file") {
            require(args.only("path", "cwd", "offsetBytes", "forceRead")) { "Unexpected arch_read_file argument." }
            val offset = args.integer("offsetBytes", 0, 0..MAX_FILE)
            return file + """
                [ -f "${'$'}file" ] && [ ! -L "${'$'}file" ] || { echo 'Expected a regular project file' >&2; exit 1; }
                bytes=$(wc -c < "${'$'}file") || exit 1
                [ "${'$'}bytes" -le $MAX_FILE ] || { echo 'File exceeds 1 MiB; use a targeted arch_run command' >&2; exit 1; }
                sum=$(sha256sum < "${'$'}file") || exit 1
                printf '%s\n' "${'$'}{sum%% *}"
                exec tail -c +${offset + 1} -- "${'$'}file"
            """.trimIndent()
        }
        require(args.only("path", "text", "cwd", "base_sha256")) { "Unexpected arch_write_file argument." }
        val content = args.string("text", 48 * 1024, empty = true)
        val encoded = Base64.getEncoder().encodeToString(content.toByteArray())
        val hash = if (args.has("base_sha256")) args.string("base_sha256", 64).also {
            require(it.matches(digest)) { "base_sha256 must be the digest from arch_read_file." }
        } else null
        val commit = if (hash == null) """
            [ ! -e "${'$'}file" ] && [ ! -L "${'$'}file" ] || { echo 'File exists; read it and pass base_sha256' >&2; exit 1; }
            mv -nT -- "${'$'}tmp" "${'$'}file" && [ ! -e "${'$'}tmp" ] || exit 1
        """.trimIndent() else """
            [ ! -L "${'$'}file" ] && [ -f "${'$'}file" ] || { echo 'Expected an existing regular file' >&2; exit 1; }
            bytes=$(wc -c < "${'$'}file") && [ "${'$'}bytes" -le $MAX_FILE ] || { echo 'File exceeds 1 MiB' >&2; exit 1; }
            sum=$(sha256sum < "${'$'}file") && [ "${'$'}{sum%% *}" = $hash ] || { echo 'File changed; read it again' >&2; exit 1; }
            chmod --reference="${'$'}file" -- "${'$'}tmp" && mv -fT -- "${'$'}tmp" "${'$'}file" || exit 1
        """.trimIndent()
        return file + """
            dir=$(dirname -- "${'$'}file") || exit 1
            tmp=$(mktemp -- "${'$'}dir/.eta-edit.XXXXXXXX") || exit 1
            trap 'rm -f -- "${'$'}tmp"' EXIT
            printf '%s' '$encoded' | base64 -d > "${'$'}tmp" || exit 1
        """.trimIndent() + "\n" + commit + "\n" + """
            if [ ! -L "${'$'}file" ] && [ -f "${'$'}file" ] && sum=$(sha256sum < "${'$'}file"); then
                printf '%s' "${'$'}{sum%% *}"
            fi
            exit 0
        """.trimIndent()
    }

    private suspend fun invoke(
        script: String, timeoutSeconds: Int?, stdoutLimit: Int = STDOUT_LIMIT, permit: EtaRootPermit? = null,
        command: Boolean = false,
    ): JSONObject = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (!executor.running()) throw IOException("The Arch session stopped.")
        val check = if (command) currentCoroutineContext()[EtaArchCheck] else null
        val stdout = BoundedStream(stdoutLimit, command)
        val stderr = BoundedStream(2048, command)
        val process = executor.command(script, permit)
        var exit: Int? = null
        var timedOut = false
        try {
            check?.start()
            if (permit == null) process.outputStream.close()
            suspend fun awaitExit(): Int {
                val buffer = ByteArray(8192)
                var code: Int? = null
                var idleMs = 15L
                while (code == null) {
                    currentCoroutineContext().ensureActive()
                    if (permit?.valid == false) throw IOException("Root permission withdrawn")
                    val exited = !process.isAlive
                    val readOut = stdout.readAvailable(process.inputStream, buffer)
                    val readErr = stderr.readAvailable(process.errorStream, buffer)
                    check?.observe(stdout.total + stderr.total)
                    if (!readOut && !readErr) {
                        if (exited) code = process.exitValue() else {
                            delay(idleMs)
                            if (command) idleMs = minOf(120L, idleMs * 2)
                        }
                    } else idleMs = 15L
                }
                return code
            }
            exit = if (timeoutSeconds == null) awaitExit() else withTimeoutOrNull(timeoutSeconds * 1000L) { awaitExit() }
            timedOut = exit == null
            val (output, outputBytes) = stdout.decode()
            JSONObject().put("exitCode", exit ?: JSONObject.NULL).put("timedOut", timedOut)
                .putOpt("stdoutTotalBytes", stdout.total.takeIf { command }).putOpt("stderrTotalBytes", stderr.total.takeIf { command })
                .put("stdout", output).put("stdoutBytes", outputBytes).put("stdoutTruncated", stdout.truncated)
                .put("stderr", stderr.decode().first).put("stderrTruncated", stderr.truncated)
        } finally {
            try {
                if (process.isAlive) executor.stopCommand(process, permit)
            } finally {
                if (permit != null) process.outputStream.closeQuietly()
                process.inputStream.closeQuietly()
                process.errorStream.closeQuietly()
                if (check != null) {
                    check.observe(stdout.total + stderr.total, ended = true)
                    check.close(exit, timedOut, stdout.decode().first, stderr.decode().first)
                }
            }
        }
    }

    private fun Closeable.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
        }
    }

    private class BoundedStream(private val limit: Int, command: Boolean) {
        private val bytes = ByteArrayOutputStream()
        private val edges = if (command) EtaCommandOutput(limit) else null
        var total = 0L
            private set
        val truncated get() = total > limit

        fun readAvailable(input: InputStream, buffer: ByteArray): Boolean {
            val available = input.available().coerceAtMost(buffer.size)
            if (available == 0) return false
            val count = input.read(buffer, 0, available)
            if (count <= 0) return false
            total += count
            if (edges != null) edges.append(buffer, count)
            else bytes.write(buffer, 0, minOf(count, limit - bytes.size()))
            return true
        }

        fun decode() = edges?.decode() ?: decodeBytes(bytes.toByteArray(), truncated)
    }

    private fun JSONObject.string(key: String, max: Int, empty: Boolean = false): String {
        val text = opt(key) as? String ?: throw IllegalArgumentException("Expected text for $key.")
        require((empty || text.isNotEmpty()) && '\u0000' !in text && text.length <= max && text.toByteArray().size <= max) {
            "Invalid or oversized $key."
        }
        return text
    }

    private fun JSONObject.integer(key: String, fallback: Int, range: IntRange): Int {
        if (!has(key)) return fallback
        return (opt(key) as? Int)?.takeIf { it in range } ?: throw IllegalArgumentException("$key must be an integer in $range.")
    }

    private fun spec(name: String, description: String, required: List<String>, vararg fields: String): EtaToolSpec {
        val props = JSONObject()
        fields.forEach { key ->
            val field = when (key) {
                "paths" -> JSONObject().put("type", "array").put("minItems", 2).put("maxItems", MAX_READS)
                    .put("uniqueItems", true).put("items", JSONObject().put("type", "string").put("minLength", 1).put("maxLength", 1024))
                "timeoutSeconds" -> JSONObject().put("type", "integer").put("minimum", 1)
                "forceRead" -> JSONObject().put("type", "boolean")
                "offsetBytes" -> JSONObject().put("type", "integer").put("minimum", 0).put("maximum", MAX_FILE)
                else -> JSONObject().put("type", "string")
            }
            props.put(key, field)
        }
        return EtaToolSpec(name, description, JSONObject().put("type", "object").put("properties", props)
            .put("additionalProperties", false).put("required", JSONArray(required)))
    }

    private companion object {
        const val MAX_READS = 6
        const val STDOUT_LIMIT = 8192
        const val MAX_FILE = 1024 * 1024
        val fileLock = Mutex()
        val digest = Regex("[0-9a-f]{64}")

        fun decodeBytes(bytes: ByteArray, truncated: Boolean, malformed: CodingErrorAction = CodingErrorAction.REPLACE): Pair<String, Int> {
            val input = ByteBuffer.wrap(bytes)
            val output = CharBuffer.allocate(input.remaining())
            val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(malformed)
            val result = decoder.decode(input, output, !truncated)
            if (result.isError) result.throwException()
            output.flip()
            return output.toString() to input.position()
        }
    }
}
