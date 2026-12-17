package dev.omalauncher.ui.home

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import dev.omalauncher.apps.HomeIntegration
import dev.omalauncher.apps.IconAnchor
import dev.omalauncher.apps.IconFrame
import dev.omalauncher.apps.iconFrame
import kotlin.math.roundToInt

internal val LocalHomeIntegration = staticCompositionLocalOf<HomeIntegration?> { null }

@Composable
internal fun rememberHomeIcon(packageName: String?): HomeIcon? {
    val integration = LocalHomeIntegration.current ?: return null
    if (packageName == null || !integration.enabled || !integration.isHome) return null
    val view = LocalView.current
    return remember(integration, view, packageName) { HomeIcon(integration, view, packageName) }
}

internal class HomeIcon(
    private val integration: HomeIntegration,
    override val view: View,
    override val packageName: String,
) : IconAnchor {
    private var position: LayoutCoordinates? = null
    val measure = Modifier.onPlaced { position = it }

    override fun frame(): IconFrame? {
        val coords = position?.takeIf { it.isAttached } ?: return null
        val rect = coords.boundsInRoot()
        if (!rect.isFinite || rect.width < coords.size.width - 1 || rect.height < coords.size.height - 1) return null
        return iconFrame(rect.left.roundToInt(), rect.top.roundToInt(), rect.width.roundToInt(), rect.height.roundToInt(), view.width, view.height)
    }

    fun launch(open: () -> Unit) = integration.fromIcon(this, open)
}
