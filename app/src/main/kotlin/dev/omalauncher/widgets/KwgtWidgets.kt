package dev.omalauncher.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.util.SizeF
import androidx.annotation.MainThread
import dev.omalauncher.KwgtBindActivity
import dev.omalauncher.Runtime
import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.math.roundToInt

@MainThread
internal class KwgtWidgets(private val context: Context, private val runtime: Runtime) {
    data class Session(val token: String, val page: Int, val columns: Int, val rows: Int)

    private data class Draft(val session: Session, val screen: Screen, val dimensions: GridDimensions, var installed: AndroidWidget? = null)

    private data class GridDimensions(val cellWidth: Float, val cellHeight: Float, val gap: Float, val turned: Boolean) {
        fun dp(width: Int, height: Int): Pair<Int, Int> {
            val (across, down) = if (turned) height to width else width to height
            return (across * cellWidth - gap).roundToInt().coerceAtLeast(1) to (down * cellHeight - gap).roundToInt().coerceAtLeast(1)
        }
    }

    private data class Consent(val token: String, val intent: Intent, val result: CompletableDeferred<Boolean>, var screen: WeakReference<KwgtBindActivity>? = null)

    private val drafts = LinkedHashMap<String, Draft>()
    private var running: String? = null
    private var pendingConsent: Consent? = null
    private val catalog get() = runtime.appWidgets
    private val widgets get() = runtime.widgets
    private val layout get() = widgets.layout
    private val manager get() = AppWidgetManager.getInstance(context)

    fun available() = versionCode() != null && catalog.resolve(PROVIDER) != null

    fun begin(page: Int): Session? {
        val screen = layout.screen
        val (cols, rows) = layout.grid ?: return null
        if (page < 1 || cols < 1 || rows < 1 || !widgets.loaded) return null
        val session = Session(UUID.randomUUID().toString(), page, cols, rows)
        if (drafts.size >= 24) drafts.keys.firstOrNull { it != running }?.let(drafts::remove)
        drafts[session.token] = Draft(session, screen, dimensions())
        return session
    }

    suspend fun apply(args: List<String>): Answer {
        val width = args.getOrNull(2)?.toIntOrNull()
        val height = args.getOrNull(3)?.toIntOrNull()
        if (args.size != 4 || args[0] != "apply" || width == null || height == null || width < 1 || height < 1) {
            return Answer.Usage("omalauncher kwgt apply <draft-id> <columns> <rows>")
        }
        val token = args[1]
        val draft = drafts[token] ?: return Answer.Denied("open Create with Codex > KWGT on the home screen to start a new draft")
        draft.installed?.let {
            val current = widgets.androidWidgets.onGrid(draft.screen).firstOrNull { widget -> widget.id == it.id }
            if (current == null || !bound(it.id)) return Answer.Error("the widget from this draft was removed; open a new KWGT draft")
            if (it.size != (width to height)) return Answer.Error("this draft was already placed; start a new KWGT draft for a second widget")
            val size = layout.cell(current.key, draft.screen)?.let { cell -> cell.w to cell.h } ?: current.size
            return success(current.copy(size = size))
        }
        if (running != null) return Answer.Error("another KWGT installation is still running; try again when it finishes")
        val info = catalog.resolve(PROVIDER) ?: return Answer.Error("install or re-enable Kustom Widget (KWGT) in the same Android profile")
        val version = versionCode() ?: return Answer.Error("this version of KWGT does not expose its external preset loader")
        if (spot(draft, width, height) == null) return noRoom(draft, width, height)
        running = token
        var id = AppWidgetManager.INVALID_APPWIDGET_ID
        var archive: File? = null
        var temp: File? = null
        var installed = false
        try {
            id = catalog.reserve(token)
            if (id <= 0) return Answer.Error("Android could not reserve an app widget ID")
            val name = "$id-${UUID.randomUUID()}.kwgt"
            val ready = File(presetDirectory(context), name).also { archive = it }
            val tmp = File(ready.parentFile, ".$name.tmp").also { temp = it }
            val title = withContext(Dispatchers.IO) {
                val relative = runtime.proot.home.relativeTo(runtime.proot.filesDir).toPath().resolve("${KwgtDraft.GUEST_DIR}/drafts/$token")
                tmp.parentFile?.mkdirs()
                val title = tmp.outputStream().use { KwgtDraft.pack(runtime.proot.filesDir, relative, it) }
                if (!tmp.renameTo(ready)) throw IOException("cannot save the generated KWGT archive")
                title
            }
            if (!catalog.bind(id, info) && !bound(id) && !askToBind(id, info)) {
                return Answer.Denied("Android did not allow the bind; keep the terminal visible and allow the launcher to add the KWGT widget")
            }
            if (!bound(id)) return Answer.Error("Android did not bind the requested KWGT widget")
            updateSize(id, draft, width, height)
            if (!waitFor(id, 12_000L) { true }) return Answer.Error("KWGT did not register the new Android widget ID; check that KWGT has completed its first-run setup")
            fire(id, name, version)
            if (!waitFor(id, 22_000L) { it.matches(title) }) {
                return Answer.Error("KWGT did not confirm the preset '$title'. Check that KWGT Pro is active and correct preset.json before retrying")
            }
            if (!bound(id)) return Answer.Error("the KWGT binding was removed while the preset was loading")
            val cell = spot(draft, width, height) ?: return noRoom(draft, width, height)
            val widget = AndroidWidget(id, draft.session.page, info.provider, title, width to height, 1 to 1)
            layout.set(widget.key, cell, draft.screen)
            if (!widgets.androidWidgets.add(widget, draft.screen)) {
                layout.clearCell(widget.key, draft.screen)
                return Answer.Error("could not save the widget on the home screen")
            }
            installed = true
            draft.installed = widget
            layout.save()
            return success(widget)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not install KWGT preset", e)
            return Answer.Error(e.message ?: "could not install the KWGT preset")
        } finally {
            val kept = installed || (id > 0 && id in widgets.androidWidgets.ids)
            if (id > 0) catalog.finishRequest(token, id, placed = kept)
            if (!kept) archive?.delete()
            temp?.delete()
            running = null
        }
    }

    fun attachConsentScreen(token: String, screen: KwgtBindActivity): Intent? =
        pendingConsent?.takeIf { it.token == token }?.also { it.screen = WeakReference(screen) }?.intent

    fun consentResult(token: String, allowed: Boolean) {
        pendingConsent?.takeIf { it.token == token }?.result?.complete(allowed)
    }

    private suspend fun askToBind(id: Int, info: AppWidgetProviderInfo): Boolean {
        val intent = catalog.bindIntent(id, info) ?: return false
        val token = UUID.randomUUID().toString()
        val result = CompletableDeferred<Boolean>()
        val consent = Consent(token, intent, result)
        pendingConsent = consent
        try {
            KwgtBindActivity.open(context, token)
            return withTimeoutOrNull(70_000L) { result.await() } == true
        } finally {
            pendingConsent = null
            if (!result.isCompleted) consent.screen?.get()?.expire()
        }
    }

    private fun bound(id: Int) = catalog.info(id)?.let { it.provider == PROVIDER && it.profile == Process.myUserHandle() } == true

    private fun spot(draft: Draft, width: Int, height: Int): Cell? {
        val cols = layout.columnsOf(draft.screen)
        val rows = layout.grid?.second?.takeIf { layout.screen == draft.screen } ?: draft.session.rows
        if (width !in 1..cols || height !in 1..rows) return null
        val onPage = widgets.itemsByPageOn(draft.screen)[draft.session.page].orEmpty()
        if (onPage.any(HomeItem::isFace)) return null
        val occupied = onPage.mapNotNull { item -> layout.cell(item.key, draft.screen)?.let { if (item.resizable) it else it.copy(w = 1, h = 1) } }.toMutableList()
        for (item in onPage.filter { layout.cell(it.key, draft.screen) == null }) {
            val (w, h) = item.size ?: (cols / 2 to 3)
            kwgtFreeCell(cols, rows, w.coerceIn(1, cols), h.coerceIn(1, rows), occupied)?.let(occupied::add)
        }
        return kwgtFreeCell(cols, rows, width, height, occupied)
    }

    private fun noRoom(draft: Draft, width: Int, height: Int) =
        Answer.Error("no open ${width}x$height rectangle on page ${draft.session.page}; try a smaller size or start on a free page")

    private fun dimensions(): GridDimensions {
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val (cellW, cellH, gap) = layout.geometry ?: run {
            val gap = (6 * density).roundToInt()
            val cell = (metrics.widthPixels - gap) / layout.columns.toFloat()
            Triple(cell, cell, gap)
        }
        return GridDimensions(cellW / density, cellH / density, gap / density, layout.turned)
    }

    private fun updateSize(id: Int, draft: Draft, width: Int, height: Int) {
        val dimensions = if (draft.screen == layout.screen) dimensions() else draft.dimensions
        val (w, h) = dimensions.dp(width, height)
        manager.updateAppWidgetOptions(id, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
            if (Build.VERSION.SDK_INT >= 31) putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w.toFloat(), h.toFloat())))
        })
    }

    private fun versionCode(): Int? = runCatching {
        val pm = context.packageManager
        if (pm.resolveContentProvider(AUTHORITY, 0)?.packageName != PACKAGE || !pm.getReceiverInfo(FIRE, 0).exported) return null
        pm.getPackageInfo(PACKAGE, 0).longVersionCode.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
    }.getOrNull()

    private fun fire(id: Int, name: String, version: Int) {
        val payload = Bundle().apply {
            putString("org.kustom.tasker.PRESET", "kfile://${context.packageName}.kustom.provider/widgets/$name")
            putInt("org.kustom.tasker.WIDGET_ID", id)
            putInt("org.kustom.tasker.extra.INT_VERSION_CODE", version)
        }
        context.sendBroadcast(Intent("com.twofortyfouram.locale.intent.action.FIRE_SETTING").setComponent(FIRE)
            .putExtra("com.twofortyfouram.locale.intent.extra.BUNDLE", payload))
    }

    private suspend fun waitFor(id: Int, timeout: Long, matches: (KwgtWidgetState) -> Boolean): Boolean =
        withTimeoutOrNull(timeout) {
            val uri = Uri.parse("content://$AUTHORITY/kwgt/$id/info")
            var ready: Boolean
            do {
                val state = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (!cursor.moveToFirst()) null else KwgtWidgetState(
                            cursor.getInt(cursor.getColumnIndexOrThrow("configured")) == 1,
                            cursor.getString(cursor.getColumnIndexOrThrow("title")),
                        )
                    }
                }
                ready = state != null && matches(state)
                if (!ready) delay(400)
            } while (!ready)
            true
        } == true

    suspend fun pruneArchives() {
        val used = widgets.androidWidgets.ids
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        withContext(Dispatchers.IO) {
            for (file in presetDirectory(context).listFiles().orEmpty()) {
                val owner = kwgtArchiveOwner(file.name.removePrefix(".").removeSuffix(".tmp")) ?: continue
                if (owner !in used && file.lastModified() < cutoff) file.delete()
            }
        }
    }

    private fun success(widget: AndroidWidget) = Answer.Ok(Obj(mapOf(
        "id" to Num(widget.id.toDouble()), "title" to Str(widget.label), "page" to Num(widget.page.toDouble()),
        "columns" to Num(widget.size.first.toDouble()), "rows" to Num(widget.size.second.toDouble()),
    )))

    companion object {
        const val PACKAGE = "org.kustom.widget"
        private const val AUTHORITY = "$PACKAGE.content"
        private const val TAG = "KWGT"
        private val FIRE = ComponentName(PACKAGE, "org.kustom.lib.tasker.FireReceiver")
        private val PROVIDER = ComponentName(PACKAGE, "$PACKAGE.providers.WidgetProvider1x1")
    }
}
