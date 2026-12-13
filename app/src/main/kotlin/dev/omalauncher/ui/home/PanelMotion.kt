package dev.omalauncher.ui.home

internal fun panelOpacity(progress: Float): Float {
    val t = progress.coerceIn(0f, 1f)
    return t * (2f - t)
}

internal fun panelTravel(progress: Float): Float {
    val rest = 1f - progress.coerceIn(0f, 1f)
    return rest * (.14f + .2f * rest)
}

internal fun stripExit(progress: Float): Float {
    val t = (progress * 2f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
