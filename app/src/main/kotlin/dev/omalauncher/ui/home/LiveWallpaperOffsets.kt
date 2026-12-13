package dev.omalauncher.ui.home

import kotlin.math.abs

internal data class WallpaperPosition(val pages: Int, val offset: Float, val scrolling: Boolean)

internal fun wallpaperPosition(pages: Int, position: Float, parallax: Boolean, scrolling: Boolean): WallpaperPosition {
    if (!parallax || pages < 2) return WallpaperPosition(pages, .5f, false)
    return WallpaperPosition(pages, (position / (pages - 1)).coerceIn(0f, 1f), scrolling)
}

internal class LiveWallpaperOffsets(
    private val setStep: (Float) -> Unit,
    private val setOffset: (Float) -> Unit,
) {
    private var pages = -1
    private var lastOffset = Float.NaN
    private var lastSentMs = 0L

    fun update(position: WallpaperPosition, nowMs: Long) {
        if (pages != position.pages) {
            setStep(if (position.pages > 1) 1f / (position.pages - 1) else 1f)
        } else {
            if (position.offset == lastOffset) return
            if (position.scrolling && (nowMs - lastSentMs < 16L || abs(position.offset - lastOffset) < .002f)) return
        }
        setOffset(position.offset)
        pages = position.pages
        lastOffset = position.offset
        lastSentMs = nowMs
    }
}
