package dev.omalauncher.widgets

import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt

internal data class FaceViewport(val left: Int, val top: Int, val width: Int, val height: Int, val density: Float)

class FaceFrame private constructor(val words: List<String>, private val w: Measure, private val h: Measure, private val x: Anchor, private val y: Anchor) {
    private data class Measure(val value: Float, val percent: Boolean) {
        fun px(span: Int, density: Float) = (if (percent) span * (value / 100f) else value * density).roundToInt()
    }

    private data class Anchor(val edge: Int, val inset: Measure) {
        fun px(span: Int, extent: Int, density: Float) = when (edge) {
            1 -> (span - extent) / 2 + inset.px(span, density)
            2 -> span - extent - inset.px(span, density)
            else -> inset.px(span, density)
        }
    }

    internal fun resolve(view: FaceViewport, fit: Boolean = false): IntRect? {
        if (view.width < 1 || view.height < 1 || !view.density.isFinite() || view.density <= 0f) return null
        val w = w.px(view.width, view.density).let { if (fit) it.coerceIn(1, view.width) else it }
        val h = h.px(view.height, view.density).let { if (fit) it.coerceIn(1, view.height) else it }
        if (w !in 1..view.width || h !in 1..view.height) return null
        val x = x.px(view.width, w, view.density).let { if (fit) it.coerceIn(0, view.width - w) else it }
        val y = y.px(view.height, h, view.density).let { if (fit) it.coerceIn(0, view.height - h) else it }
        if (x !in 0..view.width - w || y !in 0..view.height - h) return null
        return IntRect(view.left + x, view.top + y, view.left + x + w, view.top + y + h)
    }

    override fun equals(other: Any?) = other is FaceFrame && words == other.words
    override fun hashCode() = words.hashCode()

    companion object {
        private val length = Regex("([0-9]{1,5}(?:\\.[0-9]{1,3})?)(dp|%)")
        private val zero = Measure(0f, false)

        private fun measure(text: String): Measure? {
            val match = length.matchEntire(text) ?: return null
            val value = match.groupValues[1].toFloat()
            val percent = match.groupValues[2] == "%"
            return Measure(value, percent).takeIf { value <= if (percent) 100f else 10_000f }
        }

        private fun anchor(text: String, end: String): Anchor? = when {
            text == "center" -> Anchor(1, zero)
            text == end -> Anchor(2, zero)
            text.startsWith("$end-") -> measure(text.substringAfter('-'))?.let { Anchor(2, it) }
            else -> measure(text)?.let { Anchor(0, it) }
        }

        fun parse(words: List<String>): FaceFrame? {
            if (words.size != 4) return null
            val w = measure(words[0])?.takeIf { it.value > 0 } ?: return null
            val h = measure(words[1])?.takeIf { it.value > 0 } ?: return null
            val x = anchor(words[2], "right") ?: return null
            val y = anchor(words[3], "bottom") ?: return null
            return FaceFrame(words.toList(), w, h, x, y)
        }
    }
}

internal fun IntRect.intersectsFrame(other: IntRect) = left < other.right && other.left < right && top < other.bottom && other.top < bottom
