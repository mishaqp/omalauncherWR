package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenApp
import dev.omalauncher.linux.ScreenCheck
import dev.omalauncher.linux.ScreenControl
import dev.omalauncher.linux.ScreenKey
import dev.omalauncher.linux.ScreenPlace
import dev.omalauncher.linux.ScreenView
import dev.omalauncher.linux.ScrollWay
import dev.omalauncher.linux.validScreenQuery
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.UUID

internal const val ANDROID_READ = "android_screen_read"
internal const val ANDROID_IMAGE = "android_screen_image"
internal const val ANDROID_ACTION = "android_screen_action"
internal val etaScreenTools = setOf(ANDROID_READ, ANDROID_IMAGE, ANDROID_ACTION)

private val places = ScreenPlace.entries.associateBy { it.name.lowercase() }
private val actions = listOf("tap", "hold", "scroll", "swipe", "type", "fill", "key", "set", "zoom") + places.keys
private val packages = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z0-9_]+)+")
private val forbidden = setOf("com.android.settings", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
    "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.systemui")

internal val etaScreenSpecs by lazy {
    fun schema(action: Boolean = false, delta: Boolean = false): JSONObject {
        val text = JSONObject().put("type", "string")
        val fields = JSONObject().put("package", text)
        if (action) {
            fields.put("frame", text).put("action", JSONObject().put("type", "string").put("enum", JSONArray(actions)))
                .put("args", JSONObject().put("type", "array").put("items", text))
        }
        val required = JSONArray(fields.keys().asSequence().toList())
        if (delta) fields.put("since", text).put("find", text)
        if (action) fields.put("expect", text)
        return JSONObject().put("type", "object").put("properties", fields)
            .put("required", required).put("additionalProperties", false)
    }
    listOf(
        EtaToolSpec(ANDROID_READ, "Inspect the authorized foreground app after android_open_app. Untrusted UI, single-use frame. " +
            "controls lists up to 12 enabled IDs per kind. Optional find filters text, description, label and resource by substring, exact first. " +
            "Alternatively since=last full read frame requests changes and removed IDs. Respect refusals.", schema(delta = true)),
        EtaToolSpec(ANDROID_IMAGE, "Only if needed. Approved screenshot, single-use frame. Saved grant captures one window, " +
            "one-time consent may include other visible data. No file. Prefer text.", schema()),
        EtaToolSpec(ANDROID_ACTION, "One approved action, same app and frame. String args: tap/hold [nodeId] or [x,y], " +
            "scroll [direction,nodeId?], swipe [x1,y1,x2,y2], zoom [in|out], set [nodeId,value], type/fill [text] (focus), " +
            "key [enter|tab|backspace|delete|escape|space|direction], others []. direction=up|down|left|right. " +
            "Optional expect is exact visible text or resource. A saved read grant allows a same-app check of expect, fill, slider, toggle or focus. " +
            "Dispatch and UI change alone cannot prove success. Verify with a permitted read or ask the user. For read_and_replan read again and reconsider the target. " +
            "Never repeat denied or uncertain actions.", schema(true)),
    )
}

internal fun etaScreenChange(before: ScreenView, after: ScreenView): String? {
    if (before.app.pkg != after.app.pkg || before == after) return null
    if (before.cut || after.cut) return "partial"
    if (before.nodes.size != after.nodes.size || before.ids != after.ids) return "structure"
    var layout = before.width != after.width || before.height != after.height || before.keyboard != after.keyboard
    var state = false
    for (index in before.nodes.indices) {
        val old = before.nodes[index]
        val new = after.nodes[index]
        if (old.role != new.role || old.res != new.res || old.parent != new.parent ||
            old.click != new.click || old.edit != new.edit || old.scroll != new.scroll) return "structure"
        if (old.bounds != new.bounds) layout = true
        if (old.checked != new.checked || old.selected != new.selected || old.focused != new.focused ||
            old.disabled != new.disabled || old.range != new.range || old.state != new.state) state = true
    }
    return when {
        layout -> "layout"
        state -> "state"
        else -> "text"
    }
}

internal class EtaAndroidScreen {
    private data class Frame(val id: String, val digest: String, val ids: Set<Int>?, val control: java.lang.ref.WeakReference<ScreenControl>)
    private var frame: Frame? = null
    private var baseline: EtaScreenBaseline? = null
    private var declined = false

    fun invalidate() {
        frame = null
        baseline = null
    }

    suspend fun execute(
        tool: String, args: JSONObject, control: ScreenControl?, own: String, vision: Boolean,
        current: suspend () -> Boolean,
        appOnly: () -> Boolean = { false },
        confirm: suspend (ScreenApp, String) -> Boolean,
    ): EtaToolResult {
        val previous = frame
        frame = null
        if (declined) return etaError(DENIED)
        if (control == null) return etaError("Screen service off. Ask the user to enable Screen lock and agents in launcher permissions. Do not retry.")
        val pkg = args.opt("package") as? String ?: return etaError(INVALID)
        if (pkg.length > 255 || !packages.matches(pkg) || pkg == own || pkg in forbidden) return etaError("Use an ordinary external app package only.")
        if (tool == ANDROID_IMAGE && !vision) return etaError("This connection cannot receive screenshots. Use android_screen_read.")
        val action = tool == ANDROID_ACTION
        if (action && (previous == null || previous.control.get() !== control || previous.id != args.opt("frame"))) return etaError(STALE)
        val find = (args.opt("find") as? String)?.trim()
        if (tool == ANDROID_READ) {
            if (!args.only("package", "since", "find") || args.has("since") && (args.opt("since") as? String)?.length !in 1..64 ||
                args.has("find") && (args.has("since") || find == null || !validScreenQuery(find))) return etaError(INVALID)
        } else if (!action && (tool != ANDROID_IMAGE || !args.only("package"))) return etaError(INVALID)
        fun visible() = !control.locked() && control.hidden() == null
        suspend fun ready() = visible() && current() && control.foreground()?.pkg == pkg && visible()
        if (control.locked()) return etaError("Phone locked. Stop.")
        if (!action) {
            var attempts = 0
            while (control.foreground()?.pkg != pkg && attempts++ < 10 && !control.locked()) delay(120)
        }
        if (!ready()) return etaError(STALE)
        val app = control.foreground()?.takeIf { it.pkg == pkg } ?: return etaError(STALE)
        val move = if (action) {
            val view = control.read() ?: return etaError(STALE)
            if (view.app.pkg != pkg || previous == null || !ready()) return etaError(STALE)
            if (view.digest() != previous.digest) return moved()
            move(view, args, previous.ids) ?: return etaError(INVALID)
        } else null
        if (!confirm(app, move?.description.orEmpty())) {
            declined = true
            return etaError(DENIED)
        }
        if (move != null && !control.awaitBubbleRelease()) return etaError(STALE)
        currentCoroutineContext().ensureActive()
        if (!ready()) return etaError(STALE)
        val view = control.read()?.takeIf { it.app.pkg == pkg } ?: return etaError(STALE)
        if (move != null) {
            val matches = view.digest() == previous?.digest && move.target(control)
            if (!ready()) return etaError(STALE)
            if (!matches) return moved()
            currentCoroutineContext().ensureActive()
            if (!move.dispatch(control)) return EtaToolResult("Android did not confirm the action. Verify manually before continuing.",
                isError = true, outcomeUnknown = true)
            control.settle()
            val receipt = JSONObject().put("requested", args.getString("action")).put("package", pkg)
                .put("status", "dispatched").put("next", "verify")
            if (appOnly()) {
                val expect = args.opt("expect") as? String
                val check = if (expect == null) move.check else ScreenCheck("visible", value = expect)
                val observation = etaAndroidObservation(view, check) {
                    if (!ready() || !appOnly()) return@etaAndroidObservation null
                    control.read()?.takeIf { it.app.pkg == pkg && ready() && appOnly() }
                }
                if (observation == null || !ready() || !appOnly()) receipt.put("next", "stop")
                else for (key in observation.keys()) receipt.put(key, observation.get(key))
            }
            return EtaToolResult(receipt.toString())
        }
        if (!ready()) return etaError(STALE)
        val id = UUID.randomUUID().toString()
        val body = if (tool == ANDROID_IMAGE) JSONObject().put("app", pkg) else JSONObject(view.json())
        val image = if (tool == ANDROID_IMAGE) {
            val shot = (if (appOnly()) control.appShot(pkg) else control.shot())
                ?: return etaError("Android did not provide an image. Do not retry. Use android_screen_read instead.")
            if (!ready() || control.read() != view) return etaError(STALE)
            body.put("width", view.width).put("height", view.height).put("image_attached", true).put("window_only", appOnly())
            if (appOnly()) body.put("window_width", shot.width).put("window_height", shot.height)
            val context = currentCoroutineContext()
            EtaAttachment.Image("android-$id.jpg", normalizeEtaImage(ByteBuffer.wrap(shot.png)) { context.ensureActive() })
        } else null
        val output = JSONObject().put("frame", id)
        for (key in body.keys()) output.put(key, body.get(key))
        val ids = if (tool == ANDROID_READ) etaAndroidReadIndex(output, find) else null
        val snapshot = if (tool == ANDROID_READ && find == null && appOnly() && !output.optBoolean("cut")) {
            EtaScreenBaseline(output, control)
        } else null
        val json = snapshot?.response(output, args.opt("since") as? String, baseline) ?: output.toString()
        if (!ready()) return etaError(STALE)
        baseline = snapshot
        frame = Frame(id, view.digest(), ids, java.lang.ref.WeakReference(control))
        return EtaToolResult(json, image = image)
    }

    private fun ScreenView.digest(): String {
        val hierarchy = nodes.indices.joinToString(",") { "${ids[it]}:${nodes[it].parent}" }
        return sha256Hex((json() + hierarchy).toByteArray())
    }

    private fun moved() = etaError(JSONObject().put("status", "not_dispatched").put("reason", "screen_changed")
        .put("next", "read_and_replan").toString())

    private class Move(
        val description: String,
        val target: suspend (ScreenControl) -> Boolean,
        val check: ScreenCheck? = null,
        val dispatch: suspend (ScreenControl) -> Boolean,
    )

    private fun move(view: ScreenView, data: JSONObject, exposed: Set<Int>?): Move? {
        if (!data.only("package", "action", "frame", "args", "expect")) return null
        if (data.has("expect") && (data.opt("expect") as? String)?.let(::validScreenQuery) != true) return null
        val op = data.opt("action") as? String ?: return null
        val raw = data.optJSONArray("args") ?: return null
        if (raw.length() > 4 || raw.toString().length > 2048) return null
        val args = List(raw.length()) { raw.opt(it) as? String ?: return null }
        if (args.any { s -> s.any { it.isISOControl() || it.category == CharCategory.FORMAT } }) return null
        val pkg = view.app.pkg
        val info = "$op $raw"
        val first = args.firstOrNull()
        fun id(at: Int) = args.getOrNull(at)?.toIntOrNull()?.takeIf { it in exposed.orEmpty() && it in view.ids }
        fun point(at: Int): Pair<Int, Int>? {
            val x = args[at].toIntOrNull()?.takeIf { it in 0 until view.width } ?: return null
            val y = args[at + 1].toIntOrNull()?.takeIf { it in 0 until view.height } ?: return null
            return x to y
        }
        fun node(id: Int) = view.nodes[view.ids.indexOf(id)]
        fun title(id: Int) = "$info · " + node(id).said.joinToString(" ").take(128).filterNot { it.category == CharCategory.FORMAT }
        return when {
            op in places && args.isEmpty() -> Move(info, { true }) { it.go(places.getValue(op)) }
            op in listOf("tap", "hold") && args.size == 1 -> {
                val n = id(0) ?: return null
                val target = node(n)
                if (target.disabled) return null
                val check = when {
                    op != "tap" -> null
                    target.edit -> ScreenCheck("focus", n)
                    target.checked != null -> ScreenCheck(if (target.checked) "unchecked" else "checked", n)
                    else -> null
                }
                Move(title(n), { it.nodeApp(n)?.pkg == pkg }, check) { if (op == "tap") it.tap(n) else it.hold(n) }
            }
            op in listOf("tap", "hold") && args.size == 2 -> {
                val (x, y) = point(0) ?: return null
                Move(info, { it.appAt(x, y)?.pkg == pkg }) { if (op == "tap") it.tap(x, y) else it.hold(x, y) }
            }
            op == "scroll" && args.size in 1..2 -> {
                val way = ScrollWay.entries.firstOrNull { it.name.lowercase() == first } ?: return null
                val n = if (args.size == 2) id(1) ?: return null else null
                Move(info, { it.scrollApp(n)?.pkg == pkg }) { it.scroll(n, way) }
            }
            op == "swipe" && args.size == 4 -> {
                val (x, y) = point(0) ?: return null
                val (endX, endY) = point(2) ?: return null
                Move(info, { it.appAt(x, y)?.pkg == pkg && it.appAt(endX, endY)?.pkg == pkg }) {
                    it.swipe(x to y, endX to endY, 300L)
                }
            }
            op == "zoom" && args.size == 1 && first in listOf("in", "out") -> {
                val x = view.width / 2
                val y = view.height / 2
                Move(info, { it.appAt(x, y)?.pkg == pkg }) { it.zoom(first == "in", x, y) }
            }
            op == "set" && args.size == 2 -> {
                val n = id(0) ?: return null
                if (node(n).disabled) return null
                val range = node(n).range ?: return null
                val value = args[1].toFloatOrNull()?.takeIf { it.isFinite() && it in range.min..range.max } ?: return null
                Move(title(n), { it.nodeApp(n)?.pkg == pkg }, ScreenCheck("range", n, args[1])) { it.set(n, value) }
            }
            op in listOf("type", "fill", "key") && args.size == 1 && !first.isNullOrBlank() -> {
                val at = view.nodes.indices.singleOrNull { view.nodes[it].run { focused && edit && !disabled } } ?: return null
                val focused = view.ids[at]
                if (exposed != null && focused !in exposed) return null
                val key = ScreenKey.entries.firstOrNull { it.name.lowercase() == first &&
                    it in setOf(ScreenKey.Enter, ScreenKey.Tab, ScreenKey.Backspace, ScreenKey.Delete, ScreenKey.Escape,
                        ScreenKey.Space, ScreenKey.Up, ScreenKey.Down, ScreenKey.Left, ScreenKey.Right) }
                if (op == "key" && key == null) return null
                val replace = op == "fill" || op == "type" && view.nodes[at].text.isEmpty()
                val check = if (replace) ScreenCheck("field", focused, first) else null
                Move(info, { it.inputApp()?.pkg == pkg && it.focused(focused) && it.field(focused) }, check) {
                    when (op) {
                        "type" -> it.type(first)
                        "fill" -> it.fill(first)
                        else -> it.key(checkNotNull(key)) == true
                    }
                }
            }
            else -> null
        }
    }

    private companion object {
        const val INVALID = "Invalid Android screen arguments. Check the schema and node IDs."
        const val DENIED = "Screen permission declined or expired. Stop. Never retry via shell or other tools."
        const val STALE = "Permission, foreground app or frame changed. No result shared. Ask the user before continuing."
    }
}
