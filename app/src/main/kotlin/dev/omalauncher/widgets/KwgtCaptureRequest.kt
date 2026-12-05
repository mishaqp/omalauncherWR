package dev.omalauncher.widgets

import kotlin.math.min
import kotlin.math.roundToInt

internal sealed interface KwgtCaptureTarget {
    data object Current : KwgtCaptureTarget
    data class Widget(val id: Int) : KwgtCaptureTarget
    data class Page(val number: Int) : KwgtCaptureTarget
    data class Face(val name: String) : KwgtCaptureTarget
}

internal data class KwgtCaptureRequest(val target: KwgtCaptureTarget, val series: Boolean = false, val label: String? = null) {
    companion object {
        private val name = Regex("[^/\\\\\\p{Cntrl}]{1,120}\\.owl", RegexOption.IGNORE_CASE)
        private val label = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,23}")

        fun parse(args: List<String>): KwgtCaptureRequest? {
            val value = args.firstOrNull() ?: return null
            val target = when {
                value == "current" -> KwgtCaptureTarget.Current
                value.startsWith("page:") -> KwgtCaptureTarget.Page(value.substringAfter(':').toIntOrNull() ?: return null)
                name.matches(value) && !value.startsWith("-") -> KwgtCaptureTarget.Face(value)
                else -> KwgtCaptureTarget.Widget(value.toIntOrNull()?.takeIf { it > 0 } ?: return null)
            }
            var series = false
            var tag: String? = null
            val options = args.drop(1).iterator()
            while (options.hasNext()) {
                when (options.next()) {
                    "--series" -> if (series) return null else series = true
                    "--label" -> if (tag != null || !options.hasNext()) return null else {
                        tag = options.next().takeIf(label::matches) ?: return null
                    }
                    else -> return null
                }
            }
            return KwgtCaptureRequest(target, series, tag)
        }
    }
}

internal const val KWGT_CAPTURE_USAGE = "omalauncher kwgt capture <id|current|page:<number>|face.owl> [--series] [--label <name>]"
internal const val KWGT_CAPTURE_INTERVAL_MS = 250L
internal const val KWGT_CAPTURE_SAMPLES = 25
internal const val KWGT_CAPTURE_DURATION_MS = (KWGT_CAPTURE_SAMPLES - 1) * KWGT_CAPTURE_INTERVAL_MS

internal fun kwgtCaptureSlotMs(slot: Int) = slot * KWGT_CAPTURE_INTERVAL_MS
internal fun kwgtCaptureSlotOpen(slot: Int, elapsedMs: Long) = elapsedMs < kwgtCaptureSlotMs(slot + 1)

internal data class KwgtCaptureSize(val width: Int, val height: Int)

internal fun fitKwgtCaptureSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): KwgtCaptureSize {
    require(width > 0 && height > 0 && maxWidth > 0 && maxHeight > 0)
    val scale = min(1.0, min(maxWidth.toDouble() / width, maxHeight.toDouble() / height))
    return KwgtCaptureSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
}

internal data class KwgtCaptureBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun scaled(from: KwgtCaptureSize, to: KwgtCaptureSize): KwgtCaptureBox {
        require(left in 0 until right && top in 0 until bottom && right <= from.width && bottom <= from.height)
        fun px(x: Int) = (x.toDouble() * to.width / from.width).roundToInt()
        fun py(y: Int) = (y.toDouble() * to.height / from.height).roundToInt()
        val x = px(left).coerceAtMost(to.width - 1)
        val y = py(top).coerceAtMost(to.height - 1)
        return KwgtCaptureBox(x, y, px(right).coerceAtLeast(x + 1), py(bottom).coerceAtLeast(y + 1))
    }
}

internal data class KwgtCapturePage(val screen: Screen, val pages: List<Int>)
