package dev.omalauncher.apps

import android.content.Intent
import java.lang.ref.WeakReference

internal data class IconFrame(val left: Int, val top: Int, val size: Int)

internal fun iconFrame(x: Int, y: Int, width: Int, height: Int, hostWidth: Int, hostHeight: Int): IconFrame? {
    val size = minOf(width, height)
    if (size < 2 || x < 0 || y < 0 || x > hostWidth - width || y > hostHeight - height) return null
    return IconFrame(x + (width - size) / 2, y + (height - size) / 2, size)
}

internal fun repeatHome(away: Boolean, focused: Boolean, flags: Int, returning: Boolean): Boolean =
    !away && focused && flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT == 0 && !returning

internal class IconJourney<T : Any> {
    private class Launch<T : Any>(val pkg: String, val at: Long, val source: WeakReference<T>) {
        var focusedAt: Long? = null
    }

    private var launch: Launch<T>? = null

    fun start(pkg: String, at: Long, source: T) {
        launch = Launch(pkg, at, WeakReference(source))
    }

    fun regainedFocus(now: Long) {
        val current = launch ?: return
        if (current.focusedAt == null) current.focusedAt = now
    }

    fun clear() {
        launch = null
    }

    fun take(pkg: String, now: Long): T? {
        val current = launch ?: return null
        clear()
        if (now - current.at !in 0..1_800_000L || current.pkg != pkg) return null
        current.focusedAt?.let { if (now - it !in 0..500L) return null }
        return current.source.get()
    }
}
