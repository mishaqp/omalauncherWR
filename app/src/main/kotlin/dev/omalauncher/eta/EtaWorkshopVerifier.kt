package dev.omalauncher.eta

import android.content.Context
import android.graphics.BitmapFactory
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.render.Previews
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun EtaWorkshopProbeScenario.frame(program: Program, density: Float): EtaWorkshopFrameSize {
    fun pixels(dp: Int) = (dp * density).roundToInt().coerceAtLeast(1)
    val size = cells ?: return EtaWorkshopFrameSize(pixels(width), pixels(height), null)
    val cell = minOf(width / etaWorkshopProbeColumns(program), height / size.second)
    return EtaWorkshopFrameSize(pixels(cell * size.first), pixels(cell * size.second), size)
}

internal suspend fun withEtaWorkshopPreviewFile(directory: File, capture: suspend (File) -> Boolean): Boolean =
    withContext(Dispatchers.IO) {
        val out = File.createTempFile("owl-check-", ".png", directory)
        try {
            capture(out)
        } finally {
            out.delete()
            File(out.path + ".tmp").delete()
        }
    }

internal object EtaWorkshopVerifier {
    private var display: Previews? = null

    suspend fun render(context: Context, checked: EtaWorkshopChecked, scenario: EtaWorkshopProbeScenario): Boolean =
        withContext(Dispatchers.IO) {
            val size = scenario.frame(checked.program, context.resources.displayMetrics.density)
            if (size.width.toLong() * size.height > 8_500_000L) return@withContext false
            withEtaWorkshopPreviewFile(context.cacheDir) { out ->
                val captured = withContext(Dispatchers.Main.immediate) {
                    val previews = display ?: Previews(context.applicationContext).also { display = it }
                    val program = checked.program
                    val spec = WidgetSpec(File(out.parentFile, "draft.owl"), program.name, program.page, program.order, program, kind = program.kind)
                    val samples = EtaWorkshopLabData().samples(EtaWorkshopSource.usedBy(program))
                    var failed = false
                    val instance = etaWorkshopSampleInstance(checked, samples) { failed = true }
                    try {
                        instance.start(this) { true }
                        val ok = if (size.cells == null) {
                            previews.renderScreen(spec, instance, size.width, size.height, out) {}
                        } else {
                            previews.render(spec, instance, size.cells, size.width, size.height, out) {}
                        }
                        ensureActive()
                        ok && instance.loaded() && !failed
                    } finally {
                        instance.stop().invoke()
                    }
                }
                if (!captured) return@withEtaWorkshopPreviewFile false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(out.path, bounds)
                bounds.outWidth == size.width && bounds.outHeight == size.height
            }
        }
}
