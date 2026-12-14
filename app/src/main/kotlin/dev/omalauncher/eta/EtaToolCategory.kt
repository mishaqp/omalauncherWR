package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import java.util.UUID
import org.json.JSONObject

internal enum class EtaToolCategory(val wire: String) {
    Read("read"), Search("search"), ListFiles("listFiles"), Verify("verify"), Write("write"),
    Preview("preview"), Install("install"), Docs("docs"), Command("command"), Other("other"),
}

internal fun etaStoredToolCategory(value: Any?): EtaToolCategory? =
    if (value == "unknown") EtaToolCategory.Command else EtaToolCategory.entries.firstOrNull { it.wire == value }

internal data class EtaToolClassification(val category: EtaToolCategory, val readKeys: List<String> = emptyList()) {
    override fun toString() = "EtaToolClassification($category, reads=${readKeys.size})"
}

internal fun etaEventCategory(kind: String, detail: String): EtaToolClassification {
    if (kind == "commandExecution" || kind == "mcpToolCall") {
        etaStoredToolCategory(detail)?.let { return EtaToolClassification(it) }
    }
    return etaApiToolCategory(kind)
}

private const val MAX_ACTIONS = 16
private val readSalt = UUID.randomUUID().toString()
private val rangeFields = listOf("offset", "limit", "line", "startLine", "endLine", "start_line", "end_line", "range", "pages")
private val sedAddress = Regex("""\d+(?:,(?:\d+|\$))?p""")

private fun JSONObject?.field(key: String) = (this?.opt(key) as? String)?.takeIf { it.isNotBlank() && it.length <= 16_384 }

private fun absolute(path: String, cwd: String?): String =
    if (path.startsWith('/') || cwd == null) path else cwd.trimEnd('/') + "/" + path.removePrefix("./")

private fun read(paths: List<String>, cwd: String?, range: String = ""): EtaToolClassification {
    val files = paths.take(MAX_ACTIONS).filter { it.length in 1..4096 && it.isNotBlank() && it.none(Char::isISOControl) }
        .map { absolute(it, cwd) }
    val keys = files.map { sha256Hex("$readSalt\u0000$it\u0000$range".toByteArray()) }.distinct()
    val docs = files.isNotEmpty() && files.all { it.endsWith(".md", ignoreCase = true) }
    return EtaToolClassification(if (docs) EtaToolCategory.Docs else EtaToolCategory.Read, keys)
}

private fun JSONObject?.readPath(): String? =
    field("path") ?: field("file_path") ?: field("filePath") ?: field("absolute_path") ?: field("file")

private fun JSONObject?.range(): String = rangeFields.mapNotNull { name ->
    when (val value = this?.opt(name)) {
        is Number -> "$name=$value"
        is String -> value.takeIf { it.length <= 128 }?.let { "$name=$it" }
        else -> null
    }
}.joinToString(",")

internal fun etaApiToolCategory(name: String, arguments: JSONObject? = null, cwd: String? = null): EtaToolClassification {
    val folder = arguments.field("cwd")?.let { absolute(it, cwd) } ?: cwd
    return when (name) {
        "arch_read_file" -> read(listOfNotNull(arguments.readPath()), folder, "bytes:" + (arguments?.optInt("offsetBytes") ?: 0))
        "arch_read_files" -> {
            val paths = arguments?.optJSONArray("paths")
            val count = minOf(paths?.length() ?: 0, MAX_ACTIONS)
            read((0 until count).mapNotNull { paths?.opt(it) as? String }, folder, "batch:$count")
        }
        "owl_read" -> read(listOfNotNull(arguments.field("file")), EtaWorkspace.WIDGETS)
        "owl_list" -> when {
            arguments.field("verify_file") != null -> EtaToolClassification(EtaToolCategory.Verify)
            arguments.field("guide") != null -> read(listOf("guide/" + arguments.field("guide") + ".md"), null, arguments.range())
            else -> EtaToolClassification(EtaToolCategory.ListFiles)
        }
        "arch_search_files", "webSearch" -> EtaToolClassification(EtaToolCategory.Search)
        "arch_write_file", "owl_write", "fileChange" -> EtaToolClassification(EtaToolCategory.Write)
        "arch_install_package" -> EtaToolClassification(EtaToolCategory.Install)
        "arch_run", "commandExecution" -> commandCategory(arguments.field("command"), folder)
        "imageView", "viewImage", "home_capture", "widget_gallery" -> EtaToolClassification(EtaToolCategory.Preview)
        "android_widgets" -> EtaToolClassification(widgetCategory(arguments.field("action")))
        "home_page" -> EtaToolClassification(when (arguments.field("action")) {
            "inspect" -> EtaToolCategory.Read
            "preview" -> EtaToolCategory.Preview
            else -> EtaToolCategory.Write
        })
        "launcher_state" -> EtaToolClassification(EtaToolCategory.Read)
        else -> EtaToolClassification(EtaToolCategory.Other)
    }
}

internal fun etaQwenToolCategory(update: JSONObject, cwd: String? = null): EtaToolClassification {
    val raw = update.optJSONObject("rawInput")
    val folder = (raw.field("cwd") ?: raw.field("directory"))?.let { absolute(it, cwd) } ?: cwd
    return when (update.field("kind")) {
        "edit", "delete", "move", "write" -> EtaToolClassification(EtaToolCategory.Write)
        "search" -> EtaToolClassification(EtaToolCategory.Search)
        "list", "listFiles" -> EtaToolClassification(EtaToolCategory.ListFiles)
        "read" -> {
            val locations = update.optJSONArray("locations")
            val paths = raw.optPaths()
            val range = raw.range()
            if (paths.isNotEmpty()) return read(paths, folder, range)
            val pages = (0 until minOf(locations?.length() ?: 0, MAX_ACTIONS)).mapNotNull { i ->
                val location = locations?.optJSONObject(i) ?: return@mapNotNull null
                location.field("path")?.let { read(listOf(it), folder, range.ifEmpty { location.range() }) }
            }
            EtaToolClassification(pages.firstOrNull()?.category ?: EtaToolCategory.Read, pages.flatMap { it.readKeys }.distinct())
        }
        "execute" -> commandCategory(raw.field("command"), folder)
        else -> if (raw.field("command") != null) commandCategory(raw.field("command"), folder)
            else EtaToolClassification(EtaToolCategory.Other)
    }
}

private fun JSONObject?.optPaths(): List<String> {
    readPath()?.let { return listOf(it) }
    val paths = this?.optJSONArray("paths") ?: return emptyList()
    return (0 until minOf(paths.length(), MAX_ACTIONS)).mapNotNull { paths.opt(it) as? String }
}

internal fun etaCodexToolCategory(item: JSONObject, cwd: String? = null, command: String? = null): EtaToolClassification {
    val folder = item.field("cwd") ?: cwd
    val raw = item.field("command") ?: command?.takeIf { it.length <= 16_384 }
    when (val type = item.field("type")) {
        "mcpToolCall" -> return etaApiToolCategory(item.field("tool").orEmpty(), item.optJSONObject("arguments"), folder)
        "commandExecution", null -> Unit
        else -> return etaApiToolCategory(type)
    }
    val actions = item.optJSONArray("commandActions")
    if (actions == null || actions.length() !in 1..MAX_ACTIONS) return commandCategory(raw, folder)
    val parts = (0 until actions.length()).mapNotNull { i ->
        val action = actions.optJSONObject(i) ?: return@mapNotNull null
        val source = action.field("command") ?: raw.takeIf { actions.length() == 1 }
        when (action.field("type")) {
            "read" -> {
                val parsed = commandCategory(source, folder)
                if (parsed.readKeys.isNotEmpty()) parsed
                else read(listOfNotNull(action.readPath()), folder, if (source == null) action.range() else source)
            }
            "listFiles" -> EtaToolClassification(EtaToolCategory.ListFiles)
            "search" -> EtaToolClassification(EtaToolCategory.Search)
            else -> commandCategory(source, folder)
        }
    }
    if (parts.isEmpty()) return commandCategory(raw, folder)
    val category = parts.firstOrNull { it.category == EtaToolCategory.Write || it.category == EtaToolCategory.Install }?.category
        ?: parts.firstOrNull { it.category != EtaToolCategory.Command }?.category ?: EtaToolCategory.Command
    return EtaToolClassification(category, parts.flatMap { it.readKeys }.distinct().take(MAX_ACTIONS))
}

private fun widgetCategory(action: String?) = when (action) {
    "list", "inspect", "status" -> EtaToolCategory.Read
    "preview" -> EtaToolCategory.Preview
    else -> EtaToolCategory.Write
}

private fun commandCategory(command: String?, cwd: String?): EtaToolClassification {
    val unknown = EtaToolClassification(EtaToolCategory.Command)
    if (command == null || command.length > 16_384) return unknown
    var words = literalWords(command) ?: return unknown
    if (words.size == 3 && words.first().substringAfterLast('/') in setOf("sh", "bash", "zsh", "dash") &&
        words[1] in setOf("-c", "-lc")) words = literalWords(words.last()) ?: return unknown
    val tool = words.firstOrNull()?.substringAfterLast('/') ?: return unknown
    val args = words.drop(1)
    val category = when (tool) {
        "omalauncher", "phone" -> if (args.firstOrNull() == "android-widgets") widgetCategory(args.getOrNull(1)) else EtaToolCategory.Command
        "cat", "bat", "nl", "less", "more" -> return read(args.filterNot { it.startsWith('-') }, cwd)
        "head", "tail" -> {
            val offset = when (args.firstOrNull()) {
                "-n", "-c", "--lines", "--bytes" -> 2
                else -> if (args.firstOrNull()?.startsWith('-') == true) 1 else 0
            }
            return read(args.drop(offset).filterNot { it.startsWith('-') }, cwd, "$tool:" + args.take(offset).joinToString(" "))
        }
        "sed" -> when {
            args.firstOrNull()?.startsWith("-i") == true -> EtaToolCategory.Write
            args.size >= 3 && args[0] == "-n" && sedAddress.matches(args[1]) -> return read(args.drop(2), cwd, "lines:" + args[1])
            else -> EtaToolCategory.Command
        }
        "rg" -> if ("--files" in args) EtaToolCategory.ListFiles else EtaToolCategory.Search
        "grep", "egrep", "fgrep", "ag" -> EtaToolCategory.Search
        "find", "fd" -> if (args.any { it.startsWith("-exec") || it == "-delete" || it == "-x" }) EtaToolCategory.Command
            else EtaToolCategory.ListFiles
        "ls", "tree" -> EtaToolCategory.ListFiles
        "owl-check", "widget_check", "sha256sum", "md5sum", "diff", "cmp" -> EtaToolCategory.Verify
        "owl-preview", "widget_preview", "view_image" -> EtaToolCategory.Preview
        "apply_patch", "tee", "mv", "cp", "rm", "touch" -> EtaToolCategory.Write
        "pacman" -> if (args.firstOrNull()?.startsWith("-S") == true) EtaToolCategory.Install else EtaToolCategory.Command
        else -> EtaToolCategory.Command
    }
    return EtaToolClassification(category)
}

private fun literalWords(command: String): List<String>? {
    val words = mutableListOf<String>()
    val word = StringBuilder()
    var quote: Char? = null
    var escape = false
    for (c in command) {
        when {
            escape -> { word.append(c); escape = false }
            c == quote -> quote = null
            c == '\\' && quote != '\'' -> escape = true
            quote == '"' && (c == '$' || c.code == 96) -> return null
            quote != null -> word.append(c)
            c == '\'' || c == '"' -> quote = c
            c == ' ' || c == '\t' -> if (word.isNotEmpty()) {
                words += word.toString()
                word.clear()
                if (words.size > 128) return null
            }
            c.isISOControl() || c in ";&|<>()$*?[]#" || c.code == 96 -> return null
            else -> word.append(c)
        }
    }
    if (escape || quote != null) return null
    if (word.isNotEmpty()) words += word.toString()
    return words
}
