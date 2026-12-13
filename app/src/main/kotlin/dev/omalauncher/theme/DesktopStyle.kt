package dev.omalauncher.theme

import dev.omalauncher.storage.DesktopArchive
import dev.omalauncher.system.CountingInputStream
import dev.omalauncher.system.readUpTo
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW

internal object DesktopStyle {
    private const val STYLE = "style/style.toml"
    private const val COLORS = "colors.toml"
    private const val MAX_TEXT = 64 * 1024
    private val hex = Regex("#[0-9a-fA-F]{6}")
    private val palette = ColorSpec.NAMES + setOf("active_border_color", "active_tab_background", "icon_mark", "splash_accent", "splash_foreground")
    private val font = Regex("""[\p{L}\p{M}\p{N} ._+()-]{1,255}""")
    private val iconPack = Regex("""[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)*""")

    fun accepts(path: String): Boolean {
        if (path == STYLE) return true
        val parts = path.split('/', limit = 5)
        if (parts.size !in 3..4 || !themeName(parts[1])) return false
        return when (parts[0]) {
            "backgrounds" -> parts.size == 3 && imageName(parts[2])
            "themes" -> if (parts.size == 3) parts[2] == COLORS else parts[2] == "backgrounds" && imageName(parts[3])
            else -> false
        }
    }

    private fun themeName(name: String) = name.length <= 255 && ThemeDirs.isValidName(name)

    private fun fileName(name: String) = name.isNotBlank() && !name.startsWith('.') && name.trim() == name &&
        name.none { it.isISOControl() || it in "/\\:" } && name.encodeToByteArray().size <= 255

    private fun imageName(name: String) = fileName(name) && name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

    private fun encode(style: Style): String {
        val portable = style.with(Style.LOCAL_FILES_WHEN_STOPPED, false)
            .with(Style.THEME, style[Style.THEME]?.takeIf(::themeName))
            .with(Style.BACKGROUND, style[Style.BACKGROUND]?.takeIf(::imageName))
            .with(Style.ICON_PACK, style[Style.ICON_PACK]?.takeIf { it.length <= 255 && iconPack.matches(it) })
            .with(listOf(Style.FONT, Style.TERMINAL_FONT)) { style[it].takeIf(font::matches) ?: it.default }
            .with(Style.GESTURES) { setting ->
                val value = style[setting]
                when {
                    value == "none" || value == "lock" && setting == Style.DOUBLE_TAP -> value
                    setting in Style.TWO_FINGER_GESTURES && (value == "pages" || value == "settings") -> value
                    fileName(value) && value.endsWith(".owl") -> value
                    else -> setting.default
                }
            }
        return Toml.write(StyleFile.encode(emptyMap(), portable), StyleFile.HEADER)
    }

    private fun decode(text: String): Style {
        require(text.count { it == '[' || it == '{' } <= 64)
        val decoded = StyleFile.decode(Toml.parse(text))
        require(decoded.problems.isEmpty() && text == encode(decoded.style))
        return decoded.style
    }

    private fun colors(values: Map<String, String>): String =
        Toml.write(values.filter { (name, value) ->
            when (name) {
                "mode", "theme_type" -> value == "light" || value == "dark"
                else -> name in palette && hex.matches(value)
            }
        })

    fun export(files: File, stage: File, style: Style, budget: DesktopArchive.Budget = DesktopArchive.Budget()) {
        require(Files.isDirectory(files.toPath(), NOFOLLOW_LINKS))
        require(stage.mkdirs() || Files.isDirectory(stage.toPath(), NOFOLLOW_LINKS))
        val text = encode(style)
        decode(text)
        budget.add(text.encodeToByteArray().size.toLong())
        stage.write(STYLE, text)
        fun backgrounds(dir: File) {
            for (file in dir.children()) {
                if (!imageName(file.name) || !file.regular()) continue
                val path = file.relativeTo(files).invariantSeparatorsPath
                file.image(budget) { header, input ->
                    stage.create(path).use { output ->
                        output.write(header)
                        input.copyTo(output)
                    }
                }
            }
        }
        for (dir in File(files, "backgrounds").children()) {
            if (themeName(dir.name)) backgrounds(dir)
        }
        for (dir in File(files, "themes").children()) {
            if (!themeName(dir.name) || !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) continue
            val current = File(dir, COLORS)
            val legacy = File(dir, "alacritty.toml")
            val raw = when {
                current.regular() -> ThemeColors.parse(current.text())
                legacy.regular() -> ThemeColors.fromAlacritty(legacy.text())
                else -> null
            }
            val safe = raw?.let(::colors)
            if (!safe.isNullOrEmpty()) {
                budget.add(safe.encodeToByteArray().size.toLong())
                stage.write("themes/${dir.name}/$COLORS", safe)
            }
            backgrounds(File(dir, "backgrounds"))
        }
    }

    fun validate(stage: File): Style {
        require(Files.isDirectory(stage.toPath(), NOFOLLOW_LINKS))
        val budget = DesktopArchive.Budget()
        var style: Style? = null
        for (root in listOf("style", "themes", "backgrounds")) {
            val dir = File(stage, root).toPath()
            if (Files.notExists(dir, NOFOLLOW_LINKS)) continue
            require(Files.isDirectory(dir, NOFOLLOW_LINKS))
            Files.walk(dir, 3).use { paths ->
                paths.filter { !Files.isDirectory(it, NOFOLLOW_LINKS) }.forEach {
                    val file = it.toFile()
                    val path = file.relativeTo(stage).invariantSeparatorsPath
                    require(accepts(path) && file.regular())
                    when {
                        path == STYLE -> {
                            budget.add(file.length())
                            style = decode(file.text())
                        }
                        file.name == COLORS -> {
                            val text = file.text()
                            require(text.isNotEmpty() && text == colors(ThemeColors.parse(text)))
                            budget.add(file.length())
                        }
                        else -> require(file.image(budget))
                    }
                }
            }
        }
        return requireNotNull(style)
    }

    private fun File.children() =
        if (Files.isDirectory(toPath(), NOFOLLOW_LINKS)) requireNotNull(listFiles()) else emptyArray()

    private fun File.regular() = Files.isRegularFile(toPath(), NOFOLLOW_LINKS)

    private fun File.text(): String {
        val bytes = Files.newInputStream(toPath(), NOFOLLOW_LINKS).use { it.readUpTo(MAX_TEXT + 1) }
        require(bytes.size <= MAX_TEXT)
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private fun File.create(path: String): OutputStream {
        require(accepts(path))
        var dir = this
        for (part in path.substringBeforeLast('/').split('/')) {
            dir = File(dir, part)
            require(dir.mkdir() || Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS))
        }
        return Files.newOutputStream(File(this, path).toPath(), CREATE_NEW)
    }

    private fun File.write(path: String, text: String) = create(path).use { it.write(text.encodeToByteArray(throwOnInvalidSequence = true)) }

    private fun File.image(budget: DesktopArchive.Budget, copy: ((ByteArray, CountingInputStream) -> Unit)? = null): Boolean {
        val size = length()
        if (size > DesktopArchive.MAX_FILE) throw DesktopArchive.LimitExceeded()
        Files.newInputStream(toPath(), NOFOLLOW_LINKS).use { input ->
            val head = input.readUpTo(12)
            if (head.size < 12 || !matches(extension.lowercase(), head)) return false
            budget.add(size)
            if (copy != null) {
                val stream = CountingInputStream(input) { require(it + head.size <= size) }
                copy(head, stream)
                require(stream.count + head.size == size)
            }
            return true
        }
    }

    private fun matches(extension: String, head: ByteArray) = when (extension) {
        "jpg", "jpeg" -> head[0] == 0xff.toByte() && head[1] == 0xd8.toByte() && head[2] == 0xff.toByte()
        "png" -> head[0] == 0x89.toByte() && head.decodeToString(1, 8) == "PNG\r\n\u001a\n"
        "webp" -> head.decodeToString(0, 4) == "RIFF" && head.decodeToString(8, 12) == "WEBP"
        else -> false
    }
}
