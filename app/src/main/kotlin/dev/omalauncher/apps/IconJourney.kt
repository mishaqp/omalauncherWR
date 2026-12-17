package dev.omalauncher.apps

import android.content.Intent

internal data class IconFrame(val left: Int, val top: Int, val size: Int)

internal fun iconFrame(x: Int, y: Int, width: Int, height: Int, hostWidth: Int, hostHeight: Int): IconFrame? {
    val size = minOf(width, height)
    if (size < 2 || x < 0 || y < 0 || x > hostWidth - width || y > hostHeight - height) return null
    return IconFrame(x + (width - size) / 2, y + (height - size) / 2, size)
}

internal fun repeatHome(away: Boolean, focused: Boolean, flags: Int, returning: Boolean): Boolean =
    !away && focused && flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT == 0 && !returning

internal fun permitsIconReply(uid: Int, sameUser: Boolean, isRecents: (Int) -> Boolean): Boolean =
    if (uid == -1) sameUser else uid >= 0 && isRecents(uid)

internal enum class QuickstepResult {
    REPLIED, NO_LAUNCH, EXPIRED, DIFFERENT_APP, DIFFERENT_PROFILE, NO_VISIBLE_ICON, LAYOUT_CHANGED, AMBIGUOUS, COVERED,
    CALLER, INVALID, UNSUPPORTED, SEND_FAILED, DISABLED, NOT_HOME,
}

internal enum class IconSource { GRID, DOCK, WALLPAPER, TILE, FOLDER, FOLDER_ITEM, STRIP, DRAWER, MENU }

internal data class IconKey(
    val pkg: String,
    val profile: Long?,
    val activity: String? = null,
    val shortcut: String? = null,
)

internal data class IconLaunch<U>(
    val key: IconKey,
    val user: U,
    val source: IconSource,
    val anchor: Any?,
    val at: Long,
)

internal class IconJourney<U> {
    var current: IconLaunch<U>? = null
        private set

    private var focusedAt: Long? = null
    private var returned = false

    fun start(launch: IconLaunch<U>) {
        focusedAt = null
        returned = false
        current = launch
    }

    fun clear() { current = null }

    fun homeWithoutContract() { returned = true }

    fun focus(now: Long) {
        if (current != null && focusedAt == null) focusedAt = now
    }

    fun refusal(pkg: String, user: U, now: Long): QuickstepResult? {
        val launch = current ?: return QuickstepResult.NO_LAUNCH
        val focus = focusedAt
        return when {
            focus != null && now - focus > (if (returned) 90_000L else 500L) -> QuickstepResult.EXPIRED
            now - launch.at !in 0..1_800_000L -> QuickstepResult.EXPIRED
            launch.user != user -> QuickstepResult.DIFFERENT_PROFILE
            launch.key.pkg != pkg -> QuickstepResult.DIFFERENT_APP
            else -> null
        }
    }

    fun consume(launch: IconLaunch<U>): Boolean {
        if (current !== launch) return false
        clear()
        return true
    }
}

internal enum class IconMatch { ORIGINAL, SHORTCUT, COMPONENT, TASK, PACKAGE }

internal data class IconCandidate(
    val key: IconKey,
    val source: IconSource,
    val token: Any,
    val frame: IconFrame,
)

internal data class IconSelection(
    val result: QuickstepResult,
    val icon: IconCandidate? = null,
    val match: IconMatch? = null,
)

internal fun IconSelection.awaitPlacement(source: IconSource): Boolean =
    if (icon == null) result != QuickstepResult.AMBIGUOUS else source == IconSource.STRIP && icon.source != source

internal fun IconKey.match(launch: IconLaunch<*>, task: String): IconMatch? {
    if (pkg != launch.key.pkg || profile != launch.key.profile) return null
    if (shortcut != null) return IconMatch.SHORTCUT.takeIf { shortcut == launch.key.shortcut }
    return when (activity) {
        null -> null
        launch.key.activity -> IconMatch.COMPONENT
        task -> IconMatch.TASK
        else -> IconMatch.PACKAGE
    }
}

internal fun selectIcon(launch: IconLaunch<*>, task: String, candidates: List<IconCandidate>): IconSelection {
    var best: IconCandidate? = null
    var bestMatch: IconMatch? = null
    var score = Int.MAX_VALUE
    var ambiguous = false
    var packageTarget: IconCandidate? = null
    var multipleActivities = false
    var multipleFrames = false
    for (icon in candidates) {
        if (icon.source == IconSource.DRAWER || icon.source == IconSource.MENU) continue
        val match = icon.key.match(launch, task) ?: continue
        if (icon.token === launch.anchor && icon.key == launch.key) {
            return IconSelection(QuickstepResult.REPLIED, icon, IconMatch.ORIGINAL)
        }
        if (match == IconMatch.PACKAGE) {
            val first = packageTarget
            if (first == null) packageTarget = icon
            else {
                if (first.key != icon.key) multipleActivities = true
                if (first.frame != icon.frame) multipleFrames = true
            }
        }
        val sameSource = icon.source == launch.source || launch.source == IconSource.FOLDER_ITEM && icon.source == IconSource.FOLDER
        val rank = match.ordinal * 10 + when {
            sameSource && icon.key == launch.key -> 0
            icon.source == IconSource.FOLDER_ITEM -> 1
            icon.source == IconSource.DOCK -> 2
            icon.source == IconSource.FOLDER -> 4
            icon.source == IconSource.STRIP -> 5
            else -> 3
        }
        if (rank < score) {
            score = rank
            best = icon
            bestMatch = match
            ambiguous = false
        } else if (rank == score && best?.frame != icon.frame) {
            ambiguous = true
        }
    }
    if (ambiguous || bestMatch == IconMatch.PACKAGE && multipleActivities && multipleFrames) return IconSelection(QuickstepResult.AMBIGUOUS)
    if (best == null) return IconSelection(QuickstepResult.NO_VISIBLE_ICON)
    return IconSelection(QuickstepResult.REPLIED, best, bestMatch)
}
