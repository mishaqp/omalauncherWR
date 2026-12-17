package dev.omalauncher.eta

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.Rect
import android.view.Display
import android.view.View
import android.view.Window
import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.floor

internal class EtaPrivacyAnchor(
    val runtime: Runtime,
    val view: View,
    val id: String,
    val slot: HyprWindow,
    val uid: String,
    val stack: Float,
) {
    var coords: LayoutCoordinates? = null

    fun frame(): Rect? {
        val position = coords?.takeIf { it.isAttached } ?: return null
        if (!view.isAttachedToWindow || view.display?.displayId != Display.DEFAULT_DISPLAY) return null
        val box = position.boundsInWindow()
        if (!box.isFinite || box.width < position.size.width - 1f || box.height < position.size.height - 1f) return null
        return Rect(ceil(box.left).toInt(), ceil(box.top).toInt(), floor(box.right).toInt(), floor(box.bottom).toInt())
            .takeUnless { it.isEmpty }
    }
}

@Composable
internal fun etaPrivacyAnchor(
    runtime: Runtime, scene: HyprLayout, kind: HyprWindow, visible: Boolean, stack: Float,
): Modifier {
    if (!visible) return Modifier
    val view = LocalView.current
    val uid = scene.spec(kind).uid
    val anchor = remember(runtime, view, scene.id, kind, uid, stack) {
        EtaPrivacyAnchor(runtime, view, scene.id, kind, uid, stack)
    }
    DisposableEffect(anchor) {
        EtaPrivacyWindows.add(anchor)
        onDispose { EtaPrivacyWindows.remove(anchor) }
    }
    return remember(anchor) { Modifier.onPlaced { anchor.coords = it } }
}

internal class EtaPrivacyTarget(
    val scene: HyprLayout, val slot: HyprWindow, val guest: Any?,
) {
    val terminal get() = guest == null && scene.spec(slot).content == TileContent.Terminal

    fun current(runtime: Runtime): Boolean {
        if (runtime.context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) return false
        val current = runtime.widgets.hyprLayout(runtime.widgets.activePage) ?: return false
        return current.id == scene.id && slot in current.visible && (current.zoom == null || current.zoom == slot) &&
            current.spec(slot) == scene.spec(slot) && guest === currentGuest(runtime, current, slot)
    }

    companion object {
        private fun currentGuest(runtime: Runtime, scene: HyprLayout, slot: HyprWindow): Any? =
            runtime.androidWindows.tile(scene.id, slot) ?: runtime.wm.tile?.takeIf { it.pageId == scene.id && it.kind == slot }

        fun list(runtime: Runtime): List<EtaPrivacyTarget> {
            val scene = runtime.widgets.hyprLayout(runtime.widgets.activePage) ?: return emptyList()
            return scene.visible.filter { scene.zoom == null || it == scene.zoom }.mapNotNull { slot ->
                val guest = currentGuest(runtime, scene, slot)
                if (guest == null && scene.spec(slot).content == TileContent.Agent) null else EtaPrivacyTarget(scene, slot, guest)
            }
        }
    }
}

@MainThread
internal object EtaPrivacyWindows {
    private val anchors = mutableSetOf<EtaPrivacyAnchor>()
    var capturing by mutableStateOf(false)
        private set

    fun add(anchor: EtaPrivacyAnchor) { anchors.add(anchor) }

    fun remove(anchor: EtaPrivacyAnchor) { anchors.remove(anchor) }

    private fun anchor(runtime: Runtime, scene: HyprLayout, slot: HyprWindow) = anchors.singleOrNull {
        it.runtime === runtime && it.id == scene.id && it.slot == slot && it.uid == scene.spec(slot).uid
    }

    fun bounds(runtime: Runtime, scene: HyprLayout, slot: HyprWindow): Rect? =
        runCatching { anchor(runtime, scene, slot)?.frame() }.getOrNull()

    private fun crop(runtime: Runtime, target: EtaPrivacyTarget, window: Window): Rect? {
        val item = anchor(runtime, target.scene, target.slot) ?: return null
        if (item.view.rootView !== window.peekDecorView() || !item.view.isShown) return null
        val frame = item.frame() ?: return null
        for (other in anchors) {
            if (other !== item && other.view === item.view && other.stack >= item.stack &&
                other.frame()?.let { Rect.intersects(frame, it) } != false
            ) return null
        }
        return frame
    }

    suspend fun image(runtime: Runtime, target: EtaPrivacyTarget, activity: Activity, dialog: View): EtaAttachment.Image? {
        if (capturing || !target.current(runtime)) return null
        capturing = true
        try {
            withTimeoutOrNull(1_000L) { withFrameNanos { true } } ?: return null
            return runtime.etaHomeCapture.capture(
                activity, { dialog.isAttachedToWindow }, { target.current(runtime) },
                area = { window -> runCatching { crop(runtime, target, window) }.getOrNull() }, dialog = dialog,
            )?.copy(name = "$ETA_WINDOW_PREFIX${target.slot.ordinal + 1}.jpg")
        } finally {
            capturing = false
        }
    }

    suspend fun excerpt(runtime: Runtime, target: EtaPrivacyTarget, model: EtaChatModel): EtaAttachment.Text? {
        if (!target.terminal || !target.current(runtime)) return null
        val id = target.scene.sessionKey(target.slot)
        val session = runtime.windowSessions[id] ?: return null
        val credentials = model.credentials
        val content = withContext(Dispatchers.Default) {
            val text = session.vt.selectedText()?.takeIf(String::isNotBlank) ?: session.vt.text()
            etaTerminalExcerpt(credentials.fold(text) { result, config -> config.redact(result) })
        } ?: return null
        if (!target.current(runtime) || session !== runtime.windowSessions[id]) return null
        return EtaAttachment.Text("$ETA_TERMINAL_PREFIX${target.slot.ordinal + 1}.txt", content)
    }
}
