package dev.omalauncher.ui.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun awaitDrawerIdle(changes: Flow<Boolean>, stillIdle: () -> Boolean, quietPeriod: suspend () -> Unit) {
    changes.mapLatest { idle ->
        if (idle) quietPeriod()
        idle
    }.first { it && stillIdle() }
}

internal fun drawerSettlesOpen(position: Float, velocity: Float, lastDragUp: Boolean): Boolean = when {
    velocity < -800f -> true
    velocity > 800f -> false
    velocity == 0f && position > 0.05f -> lastDragUp
    else -> position > 0.2f
}
