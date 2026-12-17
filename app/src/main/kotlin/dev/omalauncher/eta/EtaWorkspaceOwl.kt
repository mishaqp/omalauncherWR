package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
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

internal fun etaCompileWorkspaceOwl(source: String): Program {
    require(source.length in 1..61_440 && source.toByteArray().size <= 61_440 && Charsets.UTF_8.newEncoder().canEncode(source))
    val program = Compiler.compile(source)
    require(program.kind == OwlKind.Widget || program.kind == OwlKind.App) { "Expected a new widget or app." }
    validateEtaVisualProgram(program, source, if (source == ETA_MONITOR) setOf("android.system") else emptySet())
    return program
}

internal class EtaWorkspaceFile(val source: String, val kind: OwlKind, val preview: EtaWidgetPreview) {
    val name = "eta-${UUID.randomUUID()}.owl"

    fun publish(root: File) {
        val dir = root.toPath()
        require(Files.isDirectory(dir, NOFOLLOW_LINKS))
        val bytes = source.toByteArray()
        require(sha256Hex(bytes) == preview.sha && etaCompileWorkspaceOwl(source).kind == kind)
        val stage = Files.createTempFile(dir, ".eta-", ".tmp")
        try {
            stage.toFile().outputStream().use { it.write(bytes); it.fd.sync() }
            synchronized(EtaOwlFiles.publishLock) {
                Files.move(stage, dir.resolve(name))
            }
        } finally {
            Files.deleteIfExists(stage)
        }
    }

    fun unchanged(root: File): Boolean = synchronized(EtaOwlFiles.publishLock) {
        EtaOwlFiles(root, name).read(name).sha == preview.sha
    }

    fun remove(root: File) = synchronized(EtaOwlFiles.publishLock) {
        require(unchanged(root)) { "OWL changed since installation." }
        Files.delete(root.toPath().resolve(name))
    }
}
