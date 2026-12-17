package dev.omalauncher.eta

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.Rect
import android.view.Display
import android.view.View
import android.view.Window
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.floor

internal data class EtaWidgetSource(val screen: Screen, val page: Int, val file: String, val stamp: Long) {
    constructor(screen: Screen, item: WidgetItem) : this(screen, item.page, item.key, item.spec.stamp)

    fun matches(screen: Screen, page: Int, items: List<HomeItem>) =
        this.screen == screen && this.page == page && items.singleOrNull { it.key == file }?.let {
            it is WidgetItem && it.page == page && it.spec.stamp == stamp
        } == true

    fun current(runtime: Runtime): Boolean {
        val engine = runtime.widgets
        return engine.loaded && engine.openScreen == null &&
            matches(engine.layout.screen, engine.activePage, engine.itemsOn(page)) && runtime.unlocked()
    }
}

private fun Runtime.unlocked() = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

internal class EtaPrivacyAnchor(
    val runtime: Runtime,
    val view: View,
    val source: EtaWidgetSource,
    private val visible: () -> Boolean,
) {
    var coords: LayoutCoordinates? = null

    fun frame(): Rect? {
        if (!visible()) return null
        val position = coords?.takeIf { it.isAttached } ?: return null
        if (!view.isAttachedToWindow || view.display?.displayId != Display.DEFAULT_DISPLAY) return null
        val box = position.boundsInWindow()
        if (!box.isFinite || box.width < position.size.width - 1f || box.height < position.size.height - 1f) return null
        return Rect(ceil(box.left).toInt(), ceil(box.top).toInt(), floor(box.right).toInt(), floor(box.bottom).toInt())
            .takeUnless { it.isEmpty }
    }
}

@MainThread
internal object EtaPrivacyWindows {
    private val anchors = mutableSetOf<EtaPrivacyAnchor>()
    var capturing by mutableStateOf(false)
        private set

    fun add(anchor: EtaPrivacyAnchor) { anchors.add(anchor) }

    fun remove(anchor: EtaPrivacyAnchor) { anchors.remove(anchor) }

    private fun crop(runtime: Runtime, source: EtaWidgetSource, window: Window): Rect? {
        val item = anchors.singleOrNull { it.runtime === runtime && it.source == source } ?: return null
        if (item.view.rootView !== window.peekDecorView() || !item.view.isShown || !source.current(runtime)) return null
        return item.frame()
    }

    suspend fun image(runtime: Runtime, source: EtaWidgetSource, index: Int, activity: Activity, dialog: View): EtaAttachment.Image? {
        if (capturing || !source.current(runtime)) return null
        capturing = true
        try {
            withTimeoutOrNull(1_000L) { withFrameNanos { true } } ?: return null
            return runtime.etaHomeCapture.capture(
                activity, { dialog.isAttachedToWindow }, { source.current(runtime) },
                area = { window -> runCatching { crop(runtime, source, window) }.getOrNull() }, dialog = dialog,
            )?.copy(name = "$ETA_WINDOW_PREFIX${index + 1}.jpg")
        } finally {
            capturing = false
        }
    }

    suspend fun excerpt(runtime: Runtime, id: String, index: Int, model: EtaChatModel): EtaAttachment.Text? {
        val window = runtime.terminalWindows[id] ?: return null
        val session = window.session ?: return null
        fun current() = runtime.unlocked() && runtime.terminalWindows[window.id] === window &&
            window.session === session && !window.ended
        if (!current()) return null
        val credentials = model.credentials
        val content = withContext(Dispatchers.Default) {
            val text = session.vt.selectedText()?.takeIf(String::isNotBlank) ?: session.vt.text()
            etaTerminalExcerpt(credentials.fold(text) { result, config -> config.redact(result) })
        } ?: return null
        if (!current()) return null
        return EtaAttachment.Text("$ETA_TERMINAL_PREFIX${index + 1}.txt", content)
    }
}
