package dev.omalauncher.ui.home

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import dev.omalauncher.apps.HomeIntegration
import dev.omalauncher.apps.IconAnchor
import dev.omalauncher.apps.IconFrame
import dev.omalauncher.apps.IconKey
import dev.omalauncher.apps.IconSource
import dev.omalauncher.apps.iconFrame
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlin.math.roundToInt

internal val LocalHomeIntegration = staticCompositionLocalOf<HomeIntegration?> { null }
internal val LocalIconCover = compositionLocalOf<(Rect) -> Boolean> { { false } }

internal fun Shortcut.iconKey(): IconKey? = component?.let { IconKey(it.packageName, profile, it.className) }
    ?: androidShortcut?.let { IconKey(it.packageName, profile, shortcut = it.id) }

@Composable
internal fun rememberHomeIcon(key: IconKey?, source: IconSource, visible: Boolean = true): HomeIcon? {
    if (key == null || !visible) return null
    return rememberHomeIcon(listOf(key), source)
}

@Composable
internal fun rememberHomeIcon(keys: List<IconKey>, source: IconSource): HomeIcon? {
    val integration = LocalHomeIntegration.current ?: return null
    if (keys.isEmpty() || !integration.enabled || !integration.isHome) return null
    val view = LocalView.current
    val covered = rememberUpdatedState(LocalHomeCovered.current)
    val cover = rememberUpdatedState(LocalIconCover.current)
    val icon = remember(integration, view, keys, source) {
        HomeIcon(integration, view, keys, source) { covered.value() || cover.value(it) }
    }
    DisposableEffect(icon) {
        integration.attach(icon)
        onDispose { integration.detach(icon) }
    }
    return icon
}

internal class HomeIcon(
    private val integration: HomeIntegration,
    override val view: View,
    override val keys: List<IconKey>,
    override val source: IconSource,
    private val cover: (Rect) -> Boolean,
) : IconAnchor {
    override val token = Any()
    private var position: LayoutCoordinates? = null
    val measure = Modifier.onPlaced { position = it }

    override fun frame(): IconFrame? {
        val coords = position?.takeIf { it.isAttached } ?: return null
        val rect = coords.boundsInRoot()
        if (!rect.isFinite || rect.width < coords.size.width - 1 || rect.height < coords.size.height - 1 || cover(rect)) return null
        return iconFrame(rect.left.roundToInt(), rect.top.roundToInt(), rect.width.roundToInt(), rect.height.roundToInt(), view.width, view.height)
    }

    fun launch(open: () -> Unit) = integration.fromIcon(this, open)
}

internal class IconOcclusion {
    private val windows = mutableMapOf<Any, Pair<Float, LayoutCoordinates>>()

    @Composable
    fun window(id: Any, z: Float): Modifier {
        DisposableEffect(id, this) { onDispose { windows.remove(id) } }
        return Modifier.onPlaced { windows[id] = z to it }
    }

    fun above(z: Float): (Rect) -> Boolean = { rect ->
        windows.values.any { (layer, box) -> layer > z && box.isAttached && box.boundsInRoot().overlaps(rect) }
    }
}
