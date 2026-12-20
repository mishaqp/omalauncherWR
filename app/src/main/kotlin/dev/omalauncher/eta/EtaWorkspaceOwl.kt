package dev.omalauncher.eta

import android.content.Context
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID

internal val ETA_SAMPLE_APP = """
    app "Eta · Counter" {
      meta { owl: 8 }
      title: "±"
      state count = 0 persist
      Column {
        padding: 18
        gap: 16
        Text { text: "${'$'}{count}"; style: title }
        Row {
          gap: 12
          Button { text: "−"; onTap: count = count - 1 }
          Button { text: "+"; onTap: count = count + 1 }
          Button { text: "0"; onTap: count = 0 }
        }
      }
    }
""".trimIndent()

internal val ETA_BATTERY = """
    widget "Eta · Battery" {
      size: 3x2
      minSize: 2x1
      source bat = android.battery every 60s
      Column {
        gap: 6
        Text { text: "${'$'}{bat.level}%"; style: title }
        Progress { value: bat.level; color: bat.level < 20 ? red : accent }
        Text { text: "${'$'}{bat.temp} °C"; style: small }
      }
    }
""".trimIndent()

internal val ETA_MONITOR = """
    widget "Eta · RAM" {
      meta { owl: 5 }
      size: 4x2
      minSize: 2x1
      source sys = android.system every 10s
      let m = sys.memory
      let pct = m.total ? m.used / m.total * 100 : 0
      Column {
        gap: 6
        Text { text: "RAM   ${'$'}{round(pct)}%"; style: title }
        Progress { value: pct; color: pct > 85 ? red : accent }
        Text { text: "${'$'}{fmtBytes(m.used)}  /  ${'$'}{fmtBytes(m.total)}"; style: small }
      }
    }
""".trimIndent()

internal fun etaCompileWorkspaceOwl(source: String): Program = compileWorkspaceOwl(source, allowFace = false)

internal fun etaCompileProjectPreview(source: String): Program = compileWorkspaceOwl(source, allowFace = true)

private fun compileWorkspaceOwl(source: String, allowFace: Boolean): Program {
    require(source.length in 1..61_440 && source.toByteArray().size <= 61_440 && Charsets.UTF_8.newEncoder().canEncode(source))
    val program = Compiler.compile(source)
    require(program.kind == OwlKind.Widget || program.kind == OwlKind.App || allowFace && program.isFace) {
        "Expected a new widget or app."
    }
    validateEtaVisualProgram(program, source, if (source == ETA_MONITOR) setOf("android.system") else emptySet())
    return program
}

internal fun etaDevelopmentUrl(value: String): String {
    val raw = value.trim()
    require(raw.isNotEmpty() && raw.length <= 2048 && value.none { it.isISOControl() || it in "\$\"\\{}" })
    require("://" !in raw || raw.startsWith("https://", true))
    val text = if (raw.startsWith("https://", true)) "https://" + raw.substring(8) else "https://$raw"
    val uri = runCatching { URI(text).parseServerAuthority() }.getOrNull()
    require(uri != null && !uri.host.isNullOrBlank() && uri.userInfo == null && (uri.port == -1 || uri.port in 1..65535))
    return uri.toASCIIString().also { require(it.length <= 2048) }
}

internal fun etaDevelopmentBrowser(url: String): String {
    val address = etaDevelopmentUrl(url)
    val host = URI(address).host
    return """
        widget "Eta · Web" {
          meta { owl: 18 }
          size: 4x3
          minSize: 2x2
          state opened = false
          Column {
            if opened {
              Browser { url: "$address"; weight: 1 }
            } else {
              Button { text: "$host"; onTap: opened = true }
            }
          }
        }
    """.trimIndent()
}

internal class EtaWorkspaceFile private constructor(
    val source: String,
    val kind: OwlKind,
    val preview: EtaWidgetPreview,
    private val extras: List<Entry>,
) {
    constructor(source: String, kind: OwlKind, preview: EtaWidgetPreview) : this(source, kind, preview, emptyList())

    private class Entry(val source: String, val draft: EtaDeskDraft?, val sha: String = sha256Hex(source.toByteArray())) {
        val name = "eta-${UUID.randomUUID()}.owl"

        fun publish(root: File) {
            val dir = root.toPath()
            val stage = Files.createTempFile(dir, ".eta-", ".tmp")
            try {
                stage.toFile().outputStream().use { it.write(source.toByteArray()); it.fd.sync() }
                Files.move(stage, dir.resolve(name))
            } finally {
                Files.deleteIfExists(stage)
            }
        }

        fun unchanged(root: File): Boolean = EtaOwlFiles(root, name).read(name).sha == sha
    }

    private val entries = listOf(Entry(source, preview.workspaceDraft, preview.sha)) + extras
    val name get() = entries.first().name
    val names get() = entries.map { it.name }
    val drafts get() = entries.associate { it.name to requireNotNull(it.draft) }
    val code get() = entries.joinToString("\n\n") { it.source }

    fun publish(root: File) {
        require(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
        require(sha256Hex(source.toByteArray()) == preview.sha && etaCompileWorkspaceOwl(source).kind == kind)
        synchronized(EtaOwlFiles.publishLock) {
            val written = mutableListOf<Entry>()
            try {
                for (entry in entries) {
                    entry.publish(root)
                    written += entry
                }
            } catch (failure: Exception) {
                for (entry in written) try {
                    if (entry.unchanged(root)) Files.delete(root.toPath().resolve(entry.name))
                } catch (cleanup: Exception) {
                    failure.addSuppressed(cleanup)
                }
                throw failure
            }
        }
    }

    fun unchanged(root: File): Boolean = synchronized(EtaOwlFiles.publishLock) {
        entries.all { it.unchanged(root) }
    }

    fun remove(root: File) = synchronized(EtaOwlFiles.publishLock) {
        require(unchanged(root)) { "OWL changed since installation." }
        for (entry in entries) Files.delete(root.toPath().resolve(entry.name))
    }

    companion object {
        fun development(context: Context, url: String, monitor: EtaWidgetPreview): EtaWorkspaceFile {
            val terminal = context.assets.open("widgets/45-terminal.owl").bufferedReader().use { it.readText() }
            val sources = listOf(terminal, etaDevelopmentBrowser(url))
            val extras = sources.map { Entry(it, EtaDeskDraft(Compiler.compile(it))) }
            return EtaWorkspaceFile(ETA_MONITOR, OwlKind.Widget, monitor, extras)
        }
    }
}
