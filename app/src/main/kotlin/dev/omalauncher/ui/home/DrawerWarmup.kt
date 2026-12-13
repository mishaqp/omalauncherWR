package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.omalauncher.Runtime
import kotlinx.coroutines.delay

private const val DRAWER_AHEAD_MS = 400L

@Composable
internal fun rememberDrawerReady(runtime: Runtime, state: LauncherState, name: String, shown: Boolean): Boolean {
    var prepared by remember(runtime, state, name) { mutableStateOf(false) }
    if (prepared) return true
    if (shown) {
        SideEffect { prepared = true }
        return true
    }

    val window = LocalWindowInfo.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(runtime, state, name, window, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            fun idle() = window.isWindowFocused && runtime.appsListed && !state.homeMoving() &&
                !state.homeCovered && !state.homeMenuOpen && state.pulled == null && state.editing == null && state.studio == null &&
                state.drawer.value == 0f && !state.drawer.isRunning && !runtime.terminals.typing &&
                runtime.widgets.openScreen == null && runtime.widgets.drawerPanel() == name

            awaitDrawerIdle(snapshotFlow { idle() }, ::idle) {
                delay(DRAWER_AHEAD_MS)
                withFrameNanos { }
            }
            prepared = true
        }
    }
    return false
}
