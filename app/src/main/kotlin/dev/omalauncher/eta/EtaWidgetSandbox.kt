package dev.omalauncher.eta

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.PorterDuff
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.scale
import dev.omalauncher.App
import dev.omalauncher.Runtime
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.theme.Palette
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.render.Previews
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class EtaWidgetPreview(
    val image: EtaAttachment.Image,
    val summary: String,
    val likelyEmpty: Boolean,
    val differencePercent: Int?,
    val sha: String,
    val workspaceDraft: EtaDeskDraft? = null,
)

internal fun etaCompileWidgetDraft(source: String): Program {
    require(source.length <= 60 * 1024 && Charsets.UTF_8.newEncoder().canEncode(source) && source.toByteArray().size <= 60 * 1024) {
        "Use valid UTF-8 source up to 60 KiB."
    }
    val program = try {
        Compiler.compile(source)
    } catch (e: CompileError) {
        throw IllegalArgumentException(Source(source).format(e))
    }
    require(program.isFace) { "Use a face for a new home page." }
    validateEtaVisualProgram(program, source)
    return program
}

internal class EtaDraftDisplay(application: Application) {
    private val rendering = Mutex()
    private val previews = Previews(application)

    suspend fun <T> render(block: suspend (Previews) -> T): T = rendering.withLock { block(previews) }

    suspend fun verify(block: suspend (Previews) -> Boolean) = render { renderer ->
        withTimeoutOrNull(3_500) { block(renderer) } == true
    }
}

internal class EtaWidgetSandbox(context: Context, private val runtime: Runtime) {
    private val app = context.applicationContext

    suspend fun render(source: String, reference: EtaAttachment.Image? = null): EtaWidgetPreview =
        withContext(Dispatchers.Default) { renderChecked(source, etaCompileWidgetDraft(source), reference) }

    suspend fun workspace(source: String): EtaWidgetPreview =
        withContext(Dispatchers.Default) {
            val program = etaCompileWorkspaceOwl(source)
            renderChecked(source, program, null).copy(workspaceDraft = EtaDeskDraft(program))
        }

    private suspend fun renderChecked(source: String, program: Program, reference: EtaAttachment.Image?): EtaWidgetPreview = withContext(Dispatchers.IO) {
        (app as App).etaDraftDisplay.render { previews ->
            val output = File.createTempFile("owl-draft-", ".png", app.cacheDir)
            try {
                val background = capture(program, output, previews)
                val target = reference?.let { decodeEtaImage(it, 240)?.asAndroidBitmap() }?.let {
                    try { it.sample() } finally { it.recycle() }
                }
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(output)) { decoder, info, _ ->
                    val size = etaImageFit(info.size.width, info.size.height, ETA_ATTACHMENT_IMAGE_EDGE)
                    decoder.setTargetSize(size.width, size.height)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                }
                try {
                    if (bitmap.hasAlpha()) Canvas(bitmap).drawColor(background, PorterDuff.Mode.DST_OVER)
                    val check = etaWidgetVisualCheck(bitmap.sample(), target)
                    val jpeg = encodeEtaJpeg(bitmap) { ensureActive() }
                    val summary = buildString {
                        append("Offscreen home draft rendered with sample device and battery data. No changes were published. ")
                        if (check.likelyEmpty) append("The preview looks blank or has very little contrast. ")
                        if (check.differencePercent != null) {
                            append("Coarse color difference from the reference is ${check.differencePercent}% across a $COLUMNS by $ROWS grid. ")
                            append("Lower is closer. This cannot verify text, exact alignment or functionality.")
                        } else if (reference != null) {
                            append("The reference could not be decoded for comparison.")
                        }
                    }.trim()
                    EtaWidgetPreview(EtaAttachment.Image("owl-draft.jpg", jpeg), summary, check.likelyEmpty,
                        check.differencePercent, sha256Hex(source.toByteArray()))
                } finally {
                    bitmap.recycle()
                }
            } finally {
                output.delete()
                File(output.path + ".tmp").delete()
            }
        }
    }

    private suspend fun capture(program: Program, output: File, previews: Previews): Int = withContext(Dispatchers.Main.immediate) {
        val layout = runtime.widgets.layout
        val grid = layout.grid ?: (layout.columns to 12)
        val cells = if (layout.turned) grid.second to grid.first else grid
        val (width, height) = layout.pagePx(app.resources.displayMetrics)
        check(width > 0 && height > 0 && width.toLong() * height <= 8_500_000) { "Unsupported home preview size." }
        val spec = WidgetSpec(File(output.parentFile, "draft.owl"), program.name, program.page, program.order, program, kind = program.kind)
        var failure: String? = null
        val instance = WidgetInstance(program, DraftServices, onError = { failure = it.take(1600) },
            linux = { false }, foreground = { true })
        try {
            instance.start(this) { true }
            val ready: suspend () -> Unit = { snapshotFlow { instance.loaded() }.first { it } }
            val ok = when (program.kind) {
                OwlKind.App -> previews.renderScreen(spec, instance, width, height, output, ready)
                OwlKind.Widget -> {
                    val size = program.size ?: (3 to 3)
                    val w = width * size.first.coerceIn(1, cells.first) / cells.first
                    val h = height * size.second.coerceIn(1, cells.second) / cells.second
                    previews.render(spec, instance, size, w, h, output, ready)
                }
                else -> previews.render(spec, instance, cells, width, height, output, ready)
            }
            ensureActive()
            failure?.let { error(it) }
            check(ok && instance.loaded()) { "Could not capture the offscreen home preview." }
            Palette.background.copy(alpha = 1f).toArgb()
        } finally {
            instance.stop().invoke()
        }
    }
}

internal fun etaDraftInstance(
    program: Program, error: (String) -> Unit, close: () -> Unit, preview: WidgetInstance.Preview? = null,
) = WidgetInstance(program, DraftServices, onError = error, onScreen = { open ->
    if (program.kind == OwlKind.Widget && preview != null) preview.screenOpen = open && program.screen != null
    else if (!open) close()
}, linux = { false }, foreground = { true }, preview = preview)

private object DraftServices : Services {
    override suspend fun cmd(command: String, timeoutSeconds: Int): ShellResult = error("Commands unavailable in previews")
    override suspend fun http(url: String, headers: Map<String, String>, timeoutSeconds: Int, body: ByteArray?,
        method: String, pin: String?): ShellResult = error("Network unavailable in previews")
    override suspend fun stream(command: String, onLine: suspend (String) -> Unit) = error("Streams unavailable in previews")
    override fun run(command: String, done: (ShellResult?) -> Unit) = done(null)
    override fun act(name: String, args: List<Value>, done: () -> Unit) = done()
    override fun guestFile(path: String): File? = null
    override fun fileUpdates(path: String) = emptyFlow<String>()
    override fun terminal(command: String?, fontSize: Double?): EmbeddedTerminal = error("Terminal unavailable in previews")
    override fun browser(url: String?, js: Boolean, zoom: Double): EmbeddedBrowser = error("Browser unavailable in previews")

    override suspend fun android(name: String): Value = when (name) {
        "device" -> Obj(mapOf("model" to Str("Phone"), "maker" to Str("Android"), "android" to Str("15"),
            "sdk" to Num(35.0), "soc" to Str("")))
        "system" -> Obj(mapOf("memory" to Obj(mapOf("used" to Num(3758096384.0), "total" to Num(8589934592.0)))))
        "battery" -> Obj(mapOf("level" to Num(80.0), "charging" to bool(false), "status" to Str("on battery"),
            "temp" to Num(28.0), "voltage" to Num(4.0), "health" to Str("good"), "plugged" to Null,
            "technology" to Str("Li-ion"), "cycles" to Num(120.0)))
        else -> Null
    }
}

private const val COLUMNS = 6
private const val ROWS = 9
private const val CELL = 16
private const val WIDTH = COLUMNS * CELL
private const val HEIGHT = ROWS * CELL

private fun Bitmap.sample(): IntArray {
    val small = scale(WIDTH, HEIGHT)
    return try {
        IntArray(WIDTH * HEIGHT).also { small.getPixels(it, 0, WIDTH, 0, 0, WIDTH, HEIGHT) }
    } finally {
        if (small !== this) small.recycle()
    }
}

internal data class EtaWidgetVisualCheck(val likelyEmpty: Boolean, val differencePercent: Int?)

internal fun etaWidgetVisualCheck(pixels: IntArray, reference: IntArray?): EtaWidgetVisualCheck {
    require(pixels.size == WIDTH * HEIGHT && (reference == null || reference.size == pixels.size))
    val delta = IntArray(COLUMNS * ROWS * 3)
    var empty = true
    for (i in pixels.indices) {
        val cell = (i / WIDTH / CELL * COLUMNS + i % WIDTH / CELL) * 3
        for (c in 0..2) {
            val shift = c * 8
            val value = (pixels[i] ushr shift) and 255
            if (abs(value - ((pixels[0] ushr shift) and 255)) >= 8) empty = false
            if (reference != null) delta[cell + c] += value - ((reference[i] ushr shift) and 255)
        }
    }
    val difference = if (reference == null) null else
        (delta.sumOf { abs(it) } * 100.0 / (pixels.size * 3 * 255)).roundToInt()
    return EtaWidgetVisualCheck(empty, difference)
}
