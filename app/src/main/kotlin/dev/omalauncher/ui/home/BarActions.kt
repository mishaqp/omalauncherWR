package dev.omalauncher.ui.home

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.eta.EtaEntryOrigin
import dev.omalauncher.eta.EtaIcon
import dev.omalauncher.eta.EtaMark
import dev.omalauncher.eta.etaUi
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

internal fun resolveBarApp(apps: List<AndroidApp>, ref: String): AndroidApp? {
    if (!ref.startsWith("app:")) return null
    val target = ref.substring(4)
    if ('/' in target) return apps.firstOrNull { it.key == target }
    return apps.singleOrNull { it.profile == null && it.component.packageName == target }
}

internal fun missingBarRefs(design: BarDesign, apps: List<AndroidApp>, images: Set<String>): Set<String> =
    design.refs().filterTo(linkedSetOf()) { ref ->
        if (ref.startsWith("image:")) ref.substring(6) !in images else resolveBarApp(apps, ref) == null
    }

@Composable
private fun barApp(ref: String): AndroidApp? {
    val catalog = (LocalContext.current.applicationContext as? App)?.runtime?.androidApps ?: return null
    return remember(catalog, ref) { derivedStateOf { resolveBarApp(catalog.apps, ref) } }.value
}

@Composable
internal fun barLabel(ref: String): String {
    if (ref.startsWith("app:")) return barApp(ref)?.spoken ?: stringResource(R.string.bar_unavailable)
    return stringResource(when (ref) {
        "eta" -> R.string.eta_surface_name
        "search" -> R.string.files_search
        "drawer" -> R.string.gestures_app_drawer
        "voice" -> R.string.permissions_mic
        "settings" -> R.string.activity_settings
        "terminal" -> R.string.activity_terminal
        "star" -> R.string.bar_star
        "heart" -> R.string.bar_heart
        "camera" -> R.string.bar_camera
        "none" -> R.string.style_icon_pack_none
        else -> R.string.eta_chat_attach_image
    })
}

@Composable
internal fun BarSymbol(icon: String, size: Int, tint: Color, modifier: Modifier = Modifier) {
    val box = modifier.size(size.dp)
    val image = when {
        icon.startsWith("image:") -> barBitmap(icon.substring(6), thumbnail = true)
        icon.startsWith("app:") -> barApp(icon)?.let { (LocalContext.current.applicationContext as? App)?.runtime?.androidApps?.icons?.get(it.key) }
        else -> null
    }
    when {
        image != null -> Image(image, null, box)
        icon == "voice" -> Box(box, contentAlignment = Alignment.Center) {
            MicIcon(tint, size.dp)
        }
        icon == "heart" || icon == "camera" -> Canvas(box) {
            val u = this.size.width / 24f
            val line = Stroke(1.7f * u)
            if (icon == "camera") {
                drawRoundRect(tint, Offset(2*u, 6*u), Size(20*u, 14*u), CornerRadius(3*u), style = line)
                drawCircle(tint, 4*u, Offset(12*u, 13*u), style = line)
                drawLine(tint, Offset(9*u, 3.5f*u), Offset(15*u, 3.5f*u), 1.7f*u)
            } else {
                val path = Path().apply {
                    moveTo(12*u, 21*u)
                    cubicTo(-8*u, 7*u, 7*u, -2*u, 12*u, 7*u)
                    cubicTo(17*u, -2*u, 32*u, 7*u, 12*u, 21*u)
                    close()
                }
                drawPath(path, tint, style = line)
            }
        }
        else -> EtaMark(when (icon) {
            "eta" -> EtaIcon.Chat
            "search" -> EtaIcon.Search
            "settings" -> EtaIcon.Settings
            "drawer" -> EtaIcon.Menu
            "terminal" -> EtaIcon.Terminal
            "star" -> EtaIcon.Star
            else -> EtaIcon.Alert
        }, tint, box)
    }
}

@Composable
internal fun BarBindings(design: BarDesign, text: Color = etaUi.text, muted: Color = etaUi.secondary) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    for ((i, button) in (design.left + design.right).withIndex()) {
        val left = i < design.left.size
        val index = if (left) i + 1 else i + 1 - design.left.size
        val side = stringResource(if (left != rtl) R.string.editor_key_left else R.string.editor_key_right)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            BarSymbol(button.icon, 22, text)
            Column {
                BasicText("$side $index", style = Mono.copy(color = muted, fontSize = TextSize.Small))
                BarBinding(stringResource(R.string.bar_tap), button.tap, text, muted)
                if (button.hold != "none") BarBinding(stringResource(R.string.bar_hold), button.hold, text, muted)
            }
        }
    }
}

@Composable
private fun BarBinding(gesture: String, ref: String, text: Color, muted: Color) {
    BasicText(gesture + " · " + barLabel(ref), style = Mono.copy(color = text, fontSize = TextSize.Small))
    if (ref.startsWith("app:")) barApp(ref)?.let { app ->
        BasicText(app.key, style = Mono.copy(color = muted, fontSize = TextSize.Small))
    }
}

@Composable
internal fun rememberBarAction(runtime: Runtime, state: LauncherState): (String) -> Unit {
    val context = LocalContext.current
    val embedded = LocalEtaEntries.current.hasEntryPoint()
    val terminalTitle = stringResource(R.string.activity_terminal)
    return remember(context, runtime, state, embedded, terminalTitle) {
        { action ->
            if (runtime.promptBar.enabled) when (action) {
                "eta" -> if (embedded) state.openEta() else runtime.openAiChat(EtaEntryOrigin.Home)
                "search", "voice" -> {
                    state.promptRequest = if (action == "voice") PromptRequest.Listen else PromptRequest.Type
                    if (state.drawerClosed) state.open()
                }
                "drawer" -> state.toggle()
                "settings" -> state.show()
                "terminal" -> {
                    state.closeNow()
                    runtime.terminal(null, terminalTitle)
                }
                else -> if (action.startsWith("app:")) {
                    val app = resolveBarApp(runtime.androidApps.apps, action)
                    if (app == null) Toast.makeText(context, R.string.bar_unavailable, Toast.LENGTH_SHORT).show()
                    else {
                        state.closeNow()
                        runtime.androidApps.open(app)
                    }
                }
            }
        }
    }
}
