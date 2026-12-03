package dev.omalauncher.eta

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class EtaColorPalette(
    val background: Int,
    val surface: Int,
    val raised: Int,
    val input: Int,
    val bubble: Int,
    val text: Int,
    val secondary: Int,
    val outline: Int,
    val accent: Int,
    val onAccent: Int,
    val accentSoft: Int,
    val danger: Int,
    val success: Int,
)

internal fun etaColorPalette(background: Int, surface: Int, foreground: Int, muted: Int, outline: Int, accent: Int, danger: Int, success: Int): EtaColorPalette {
    val light = luminance(background) > .28
    val outer = normalizedSurface(background, light, if (light) .65 else .10)
    val tone = if (light) BLACK else WHITE
    val tonalSurface = normalizedSurface(mix(mix(outer, surface, .24), tone, if (light) .035 else .056), light, if (light) .54 else .14)
    val raised = normalizedSurface(mix(mix(outer, surface, .19), tone, if (light) .080 else .106), light, if (light) .46 else .16)
    val input = normalizedSurface(mix(mix(outer, surface, .20), tone, if (light) .056 else .081), light, if (light) .49 else .15)
    val bubble = normalizedSurface(mix(raised, accent, if (light) .11 else .14), light, if (light) .45 else .17)
    val accentSoft = normalizedSurface(mix(tonalSurface, accent, if (light) .105 else .15), light, if (light) .47 else .16)
    val surfaces = listOf(outer, tonalSurface, raised, input, bubble, accentSoft)
    val text = readable(foreground, surfaces, 7.0)
    val secondary = readable(mix(muted, text, .36), surfaces, 4.5)
    val emphasis = readable(accent, surfaces, 4.5)
    return EtaColorPalette(
        outer, tonalSurface, raised, input, bubble, text, secondary, readable(outline, surfaces, 3.0),
        emphasis, readable(outer, listOf(emphasis), 4.5), accentSoft,
        readable(danger, surfaces, 4.5), readable(success, surfaces, 4.5),
    )
}

internal fun etaContrast(a: Int, b: Int): Double {
    val x = luminance(a)
    val y = luminance(b)
    return (max(x, y) + .05) / (min(x, y) + .05)
}

private fun normalizedSurface(candidate: Int, light: Boolean, limit: Double): Int {
    fun valid(value: Int) = if (light) luminance(value) >= limit else luminance(value) <= limit
    if (valid(candidate)) return rgb(candidate)
    val end = if (light) WHITE else BLACK
    var low = 0.0
    var high = 1.0
    repeat(10) {
        val weight = (low + high) / 2
        if (valid(mix(candidate, end, weight))) high = weight else low = weight
    }
    return mix(candidate, end, high).takeIf(::valid) ?: end
}

private fun readable(candidate: Int, surfaces: List<Int>, ratio: Double): Int {
    fun least(value: Int) = surfaces.minOf { etaContrast(it, value) }
    val base = rgb(candidate)
    if (least(base) >= ratio) return base
    val edge = if (least(BLACK) > least(WHITE)) BLACK else WHITE
    if (least(edge) < ratio) return edge
    var low = 0.0
    var high = 1.0
    repeat(10) {
        val weight = (low + high) / 2
        if (least(mix(base, edge, weight)) >= ratio) high = weight else low = weight
    }
    val result = mix(base, edge, high)
    return if (least(result) >= ratio) result else edge
}

private fun luminance(value: Int): Double {
    fun channel(shift: Int): Double {
        val s = ((value ushr shift) and 255) / 255.0
        return if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)
    }
    return .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
}

private fun mix(a: Int, b: Int, p: Double): Int {
    fun channel(shift: Int): Int {
        val x = (a ushr shift) and 255
        val y = (b ushr shift) and 255
        return (x + (y - x) * p).roundToInt() shl shift
    }
    return BLACK or channel(16) or channel(8) or channel(0)
}

private fun rgb(value: Int) = value or BLACK
private const val BLACK = -16777216
private const val WHITE = -1
