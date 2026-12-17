package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.apps.IconSource
import dev.omalauncher.apps.iconKey
import dev.omalauncher.widgets.render.LocalPanelIcons
import dev.omalauncher.widgets.render.LocalPanelMenuAction
import dev.omalauncher.widgets.render.PanelIconHost

@Composable
internal fun WithPanelIcons(
    apps: AndroidAppCatalog,
    state: LauncherState,
    source: IconSource,
    content: @Composable () -> Unit,
) {
    val integration = apps.openAnimation.integration
    val host = if (integration.enabled && integration.isHome) {
        remember(apps, state, source) { PanelIcons(apps, state, source) }
    } else null
    CompositionLocalProvider(
        LocalHomeIntegration provides integration,
        LocalPanelIcons provides host,
        LocalPanelMenuAction provides { inst, dismiss -> EtaAppMenu(apps, state, inst, dismiss) },
        content = content,
    )
}

private class PanelIcons(
    private val apps: AndroidAppCatalog,
    state: LauncherState,
    private val source: IconSource,
) : PanelIconHost {
    private val visible by derivedStateOf {
        if (source == IconSource.DRAWER) state.drawer.value > 0.01f
        else state.drawerClosed && state.barShift() == 0f
    }
    private val shortcuts by derivedStateOf { apps.shortcuts.associateBy { it.key } }

    @Composable
    override fun measure(key: String): Modifier {
        if (!visible) return Modifier
        val target = when {
            key.startsWith("a:") -> apps.byKey[key.substring(2)]?.takeUnless { apps.paused(it.profile) }?.iconKey()
            key.startsWith("s:") -> shortcuts[key.substring(2)]?.takeUnless { apps.paused(it.profile) }?.iconKey()
            else -> null
        }
        return rememberHomeIcon(target, source)?.measure ?: Modifier
    }

    override fun activate(open: () -> Unit) {
        if (visible) apps.openAnimation.integration.fromPanel(source, open) else open()
    }
}
