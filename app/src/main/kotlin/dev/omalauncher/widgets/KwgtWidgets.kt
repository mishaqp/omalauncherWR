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
import android.provider.Settings
import android.util.Log
import android.util.SizeF
import androidx.annotation.MainThread
import dev.omalauncher.KwgtBindActivity
import dev.omalauncher.Runtime
import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.linux.Proot
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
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
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID
import kotlin.math.roundToInt

@MainThread
internal class KwgtWidgets(private val context: Context, private val runtime: Runtime) {
    data class Session(val token: String, val page: Int, val columns: Int, val rows: Int, val seedPath: String? = null)

    private data class Draft(val session: Session, val screen: Screen, val dimensions: GridDimensions, var target: Target? = null)

    private data class Target(val id: Int, var archive: File, var awaiting: File? = null)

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
    private val revisions = KwgtRevisions(presetDirectory(context))

    fun available() = versionCode() != null && catalog.resolve(PROVIDER) != null

    fun begin(page: Int): Session? {
        val screen = layout.screen
        val (cols, rows) = layout.grid ?: return null
        if (page < 1 || cols < 1 || rows < 1 || !widgets.loaded) return null
        val session = Session(UUID.randomUUID().toString(), page, cols, rows)
        rememberDraft(Draft(session, screen, dimensions()))
        return session
    }

    fun canEdit(widget: AndroidWidget) = widget.provider == PROVIDER && bound(widget.id) && archives().any { kwgtArchiveOwner(it.name) == widget.id }

    suspend fun beginEdit(widget: AndroidWidget): Session? {
        if (!canEdit(widget)) return null
        val screen = layout.screen
        val (cols, rows) = layout.grid ?: return null
        val dimensions = dimensions()
        val source = activeArchive(widget.id) ?: return null
        val seed = withContext(Dispatchers.IO) {
            val dir = Files.createTempDirectory(context.noBackupFilesDir.toPath(), EDIT_SEED).toFile()
            try {
                KwgtDraft.seed(source, dir)
                Files.move(dir.toPath(), File(runtime.proot.runtimeDir, dir.name).toPath(), ATOMIC_MOVE)
                "${Proot.GUEST_RUNTIME_DIR}/${dir.name}"
            } catch (e: Exception) {
                LauncherData.deleteTree(dir)
                throw e
            }
        }
        val session = Session(UUID.randomUUID().toString(), widget.page, cols, rows, seed)
        rememberDraft(Draft(session, screen, dimensions, Target(widget.id, source)))
        return session
    }

    private fun rememberDraft(draft: Draft) {
        if (drafts.size >= 24) drafts.keys.firstOrNull { it != running }?.let(drafts::remove)
        drafts[draft.session.token] = draft
    }

    suspend fun handle(args: List<String>): Answer {
        val command = args.firstOrNull()
        val token = args.getOrNull(1)
        if (token == null || command !in setOf("apply", "apps")) return Answer.Usage(KWGT_USAGE)
        val draft = drafts[token] ?: return Answer.Denied("open Create with Codex > KWGT or Edit on an existing KWGT widget to start a draft")
        if (command == "apps") return if (args.size == 3 && args[2].isNotBlank()) apps(args[2]) else Answer.Usage(KWGT_USAGE)
        val width = args.getOrNull(2)?.toIntOrNull()
        val height = args.getOrNull(3)?.toIntOrNull()
        if (args.size != 2 && (args.size != 4 || width == null || height == null || width < 1 || height < 1)) return Answer.Usage(KWGT_USAGE)
        if (running != null) return Answer.Error("another KWGT change is still running; try again when it finishes")
        draft.target?.let { target ->
            val current = placement(draft, target.id) ?: return Answer.Error("the widget from this draft was removed")
            if (width != null && height != null && current.size != (width to height)) {
                return Answer.Usage("apply to the existing widget without dimensions; change its size on the home screen if needed")
            }
            return update(draft, target)
        }
        if (width == null || height == null) return Answer.Usage("include <columns> <rows> to place a new KWGT widget")
        return install(draft, width, height)
    }

    private fun apps(query: String): Answer {
        if (!runtime.androidApps.listed) return Answer.Error("Android apps are still loading; retry the lookup")
        val text = query.trim()
        val matching = runtime.androidApps.apps.filter { app ->
            app.user == Process.myUserHandle() && (app.label.contains(text, ignoreCase = true) || app.component.flattenToString().contains(text, ignoreCase = true))
        }.sortedWith(compareBy({ !it.label.equals(text, ignoreCase = true) }, { it.label })).take(25)
        return Answer.Ok(Lst(matching.map { app ->
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
                .putExtra("org.kustom.intent.label", app.label).toUri(Intent.URI_INTENT_SCHEME)
            Obj(mapOf("label" to Str(app.label), "component" to Str(app.component.flattenToString()), "tap" to Json.parseOrText(kwgtLaunchTap(intent).toString())))
        }))
    }

    private suspend fun install(draft: Draft, width: Int, height: Int): Answer {
        val info = catalog.resolve(PROVIDER) ?: return Answer.Error("install or re-enable Kustom Widget (KWGT) in the same Android profile")
        val version = versionCode() ?: return Answer.Error("this version of KWGT does not expose its external preset loader")
        if (spot(draft, width, height) == null) return noRoom(draft, width, height)
        val token = draft.session.token
        running = token
        var id = AppWidgetManager.INVALID_APPWIDGET_ID
        var archive: File? = null
        var installed = false
        try {
            id = catalog.reserve(token)
            if (id <= 0) return Answer.Error("Android could not reserve an app widget ID")
            val ready = newArchive(id).also { archive = it }
            val title = pack(draft, ready, edit = false)
            if (!catalog.bind(id, info) && !bound(id) && !askToBind(id, info)) {
                return Answer.Denied("Android did not allow the bind; keep the terminal visible and allow the launcher to add the KWGT widget")
            }
            if (!bound(id)) return Answer.Error("Android did not bind the requested KWGT widget")
            updateSize(id, draft, width, height)
            if (awaitStatus(id, 12_000L) { true } == null) return Answer.Error("KWGT did not register the new Android widget ID; check that KWGT has completed its first-run setup")
            fire(id, ready.name, version)
            if (awaitStatus(id, 22_000L) { it.matches(title) } == null) {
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
            draft.target = Target(id, ready)
            layout.save()
            return success(widget, "placed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not install KWGT preset", e)
            return Answer.Error(e.message ?: "could not install the KWGT preset")
        } finally {
            val kept = installed || (id > 0 && id in widgets.androidWidgets.ids)
            if (id > 0) catalog.finishRequest(token, id, placed = kept)
            if (!kept) archive?.delete()
            running = null
        }
    }

    private suspend fun update(draft: Draft, target: Target): Answer {
        val id = target.id
        val version = versionCode() ?: return Answer.Error("this version of KWGT does not expose its external preset loader")
        if (!bound(id)) return Answer.Error("the original KWGT widget is no longer bound")
        running = draft.session.token
        var archive: File? = null
        var sent = false
        try {
            val observed = status(id)
            val boot = bootCount()
            val previous = withContext(Dispatchers.IO) {
                if (!revisions.reconcile(id, observed, retireUnfetched = true, bootCount = boot)) return@withContext null
                activeKwgtArchive(archives(), id, observed)
            } ?: return Answer.Error("KWGT has not confirmed the current revision. Wait for KWGT to finish loading before applying another edit")
            if (previous != target.archive && previous != target.awaiting) {
                return Answer.Error("the widget was changed in another edit; reopen Edit on that widget to read the current preset")
            }
            target.archive = previous
            val next = newArchive(id).also { archive = it }
            val title = pack(draft, next, edit = true)
            val marker = KwgtDraft.revisionTitle(title, next.name)
            if (!bound(id) || placement(draft, id) == null) return Answer.Error("the original KWGT widget was removed")
            withContext(Dispatchers.IO) { revisions.stage(previous, next, marker, bootCount = boot) }
            if (!bound(id) || placement(draft, id) == null) return Answer.Error("the original KWGT widget was removed")
            fire(id, next.name, version)
            sent = true
            target.awaiting = next
            val confirmed = awaitStatus(id, 22_000L) { it.matches(marker) }
            if (confirmed == null) {
                withContext(Dispatchers.IO) { revisions.reconcile(id, null, retireUnfetched = true) }
                return Answer.Error("KWGT has not confirmed the new revision. The same Android widget is still in place. Check KWGT Pro and retry if needed")
            }
            if (!bound(id)) return Answer.Error("the KWGT widget was removed while the revision was loading")
            val current = placement(draft, id) ?: return Answer.Error("the KWGT widget no longer has a home placement")
            target.archive = next
            target.awaiting = null
            withContext(Dispatchers.IO) { revisions.reconcile(id, confirmed, retireUnfetched = false) }
            return success(current.copy(label = title), "updated")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not update KWGT preset", e)
            return Answer.Error(e.message ?: "could not update the KWGT widget")
        } finally {
            if (!sent) archive?.delete()
            running = null
        }
    }

    private fun placement(draft: Draft, id: Int): AndroidWidget? {
        val item = widgets.androidWidgets.onGrid(draft.screen).firstOrNull { it.id == id } ?: return null
        val size = layout.cell(item.key, draft.screen)?.let { it.w to it.h } ?: item.size
        return item.copy(size = size)
    }

    private fun archives() = presetDirectory(context).listFiles().orEmpty().toList()

    private suspend fun activeArchive(id: Int): File? {
        val state = status(id)
        return withContext(Dispatchers.IO) {
            revisions.reconcile(id, state, retireUnfetched = false, bootCount = bootCount())
            activeKwgtArchive(archives(), id, state)
        }
    }

    private fun bootCount(): Int? = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    }.getOrNull()

    private fun newArchive(id: Int) = File(presetDirectory(context), "$id-${UUID.randomUUID()}.kwgt")

    private suspend fun pack(draft: Draft, archive: File, edit: Boolean): String = withContext(Dispatchers.IO) {
        val relative = runtime.proot.home.relativeTo(runtime.proot.filesDir).toPath().resolve("${KwgtDraft.GUEST_DIR}/drafts/${draft.session.token}")
        val tmp = File(archive.parentFile, ".${archive.name}.tmp")
        try {
            tmp.parentFile?.mkdirs()
            val title = tmp.outputStream().use { KwgtDraft.pack(runtime.proot.filesDir, relative, it, archive.name.takeIf { edit }) }
            if (!tmp.renameTo(archive)) throw IOException("cannot save the generated KWGT archive")
            title
        } finally {
            tmp.delete()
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

    private suspend fun awaitStatus(id: Int, timeout: Long, matches: (KwgtWidgetState) -> Boolean): KwgtWidgetState? =
        withTimeoutOrNull(timeout) {
            var ready: KwgtWidgetState?
            do {
                ready = status(id)?.takeIf(matches)
                if (ready == null) delay(400)
            } while (ready == null)
            ready
        }

    private suspend fun status(id: Int): KwgtWidgetState? = withContext(Dispatchers.IO) {
        val uri = Uri.parse("content://$AUTHORITY/kwgt/$id/info")
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else KwgtWidgetState(
                cursor.getInt(cursor.getColumnIndexOrThrow("configured")) == 1,
                cursor.getString(cursor.getColumnIndexOrThrow("title")),
            )
        }
    }

    suspend fun pruneArchives() {
        val used = widgets.androidWidgets.ids
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        withContext(Dispatchers.IO) {
            revisions.prune(used, cutoff)
            for (file in context.noBackupFilesDir.listFiles().orEmpty()) {
                if (file.name.startsWith(EDIT_SEED) && file.lastModified() < cutoff) LauncherData.deleteTree(file)
            }
        }
    }

    private fun success(widget: AndroidWidget, operation: String) = Answer.Ok(Obj(mapOf(
        "id" to Num(widget.id.toDouble()), "title" to Str(widget.label), "page" to Num(widget.page.toDouble()),
        "columns" to Num(widget.size.first.toDouble()), "rows" to Num(widget.size.second.toDouble()),
        "operation" to Str(operation),
    )))

    companion object {
        const val PACKAGE = "org.kustom.widget"
        private const val AUTHORITY = "$PACKAGE.content"
        private const val TAG = "KWGT"
        private const val EDIT_SEED = "omalauncher-kwgt-edit-"
        private const val KWGT_USAGE = "omalauncher kwgt apply <draft-id> [<columns> <rows>] | kwgt apps <draft-id> <name>"
        private val FIRE = ComponentName(PACKAGE, "org.kustom.lib.tasker.FireReceiver")
        private val PROVIDER = ComponentName(PACKAGE, "$PACKAGE.providers.WidgetProvider1x1")
    }
}
