package dev.omalauncher.widgets

import android.app.Activity
import android.app.ActivityManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Process
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.util.SizeF
import androidx.annotation.MainThread
import dev.omalauncher.KwgtBindActivity
import dev.omalauncher.MainActivity
import dev.omalauncher.Runtime
import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.linux.Proot
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID
import kotlin.math.roundToInt

@MainThread
internal class KwgtWidgets(private val context: Context, private val runtime: Runtime) {
    data class Session(val token: String, val page: Int, val columns: Int, val rows: Int, val seedPath: String? = null, val face: String? = null)

    private data class Draft(val session: Session, val metrics: HomeGridMetrics, val remote: Boolean, var target: Target? = null, val newGrid: Boolean = false, val seedDir: File? = null, val nativeDesign: Boolean = false, val emptyPage: Boolean = false) {
        val screen get() = metrics.screen
    }

    private data class Spot(
        val page: Int,
        val metrics: HomeGridMetrics,
        val cell: Cell?,
        val mainPage: Int,
        val frame: FaceFrame? = null,
        val rect: androidx.compose.ui.unit.IntRect? = null,
    )

    private data class Target(val id: Int, var archive: File, var awaiting: File? = null, val firstFrame: KwgtPlacedFrame? = null)

    private data class GridDimensions(val cellWidth: Float, val cellHeight: Float, val gap: Float, val turned: Boolean) {
        fun dp(width: Int, height: Int): Pair<Int, Int> {
            val (across, down) = if (turned) height to width else width to height
            return (across * cellWidth - gap).roundToInt().coerceAtLeast(1) to (down * cellHeight - gap).roundToInt().coerceAtLeast(1)
        }
    }

    private data class Consent(val token: String, val intent: Intent, val result: CompletableDeferred<Boolean>, var screen: WeakReference<KwgtBindActivity>? = null)

    private val drafts = KwgtDraftSessions<Draft> { it.seedDir }
    private var running: String? = null
    private var pendingConsent: Consent? = null
    private val catalog get() = runtime.appWidgets
    private val widgets get() = runtime.widgets
    private val layout get() = widgets.layout
    private val manager get() = AppWidgetManager.getInstance(context)
    private val revisions = KwgtRevisions(presetDirectory(context))
    private val statusQuery = KwgtStatusQuery(5_000L, ::CancellationSignal, CancellationSignal::cancel)
    private val previewQuery = KwgtStatusQuery(5_000L, ::CancellationSignal, CancellationSignal::cancel)
    private val previewFiles by lazy { KwgtPreviewFiles(context.noBackupFilesDir, runtime.proot.runtimeDir) }
    private var previewBusy = false
    private var captureOrigin: WeakReference<Activity>? = null

    fun available() = versionCode() != null && catalog.resolve(PROVIDER) != null

    fun begin(target: String, remote: Boolean = false, nativeDesign: Boolean = false): Session? {
        if (!widgets.loaded || (remote && !widgets.home.acceptsPlacements)) return null
        val screen = layout.screen
        val pages = widgets.itemsByPageOn(screen)
        val next = newGridPage(pages)
        val page = when (target) {
            "new-grid" -> next
            "current" -> widgets.activePage
            else -> target.toIntOrNull() ?: facePage(screen, target) ?: return null
        }
        if (page !in pages && page != next && !(page == 1 && pages.isEmpty())) return null
        val face = layout.owner(pages[page].orEmpty(), screen)?.key
        if (isFacePage(page) && face == null) return null
        val metrics = layout.measured(face != null) ?: return null
        val session = Session(UUID.randomUUID().toString(), page, metrics.columns, metrics.rows, face = face)
        rememberDraft(Draft(session, metrics, remote, newGrid = target == "new-grid", nativeDesign = nativeDesign, emptyPage = page !in pages))
        return session
    }

    fun canEdit(widget: AndroidWidget) = widget.provider == PROVIDER && bound(widget.id) && archives().any { kwgtArchiveOwner(it.name) == widget.id }

    suspend fun beginEdit(widget: AndroidWidget, remote: Boolean = false, nativeDesign: Boolean = false): Session? {
        if (!canEdit(widget)) return null
        val screen = layout.screen
        val face = layout.owner(widgets.itemsOn(widget.page))?.key
        val metrics = layout.measured(face != null) ?: return null
        val source = activeArchive(widget.id) ?: return null
        val token = UUID.randomUUID().toString()
        if (nativeDesign) {
            val session = Session(token, widget.page, metrics.columns, metrics.rows, face = face)
            rememberDraft(Draft(session, metrics, remote, Target(widget.id, source), nativeDesign = true))
            return session
        }
        val seed = File(runtime.proot.runtimeDir, "$EDIT_SEED$token")
        var remembered = false
        try {
            withContext(Dispatchers.IO) {
                val dir = Files.createTempDirectory(context.noBackupFilesDir.toPath(), EDIT_SEED).toFile()
                try {
                    KwgtDraft.seed(source, dir)
                    Files.move(dir.toPath(), seed.toPath(), ATOMIC_MOVE)
                } finally {
                    discardKwgtEditSeed(dir)
                }
            }
            val session = Session(token, widget.page, metrics.columns, metrics.rows, "${Proot.GUEST_RUNTIME_DIR}/${seed.name}", face)
            rememberDraft(Draft(session, metrics, remote, Target(widget.id, source), seedDir = seed))
            remembered = true
            return session
        } finally {
            if (!remembered) withContext(Dispatchers.IO + NonCancellable) { discardKwgtEditSeed(seed) }
        }
    }

    private fun rememberDraft(draft: Draft) = drafts.remember(draft.session.token, draft, running)

    suspend fun nativeDesignSeed(token: String): JSONObject? {
        val draft = requireNotNull(drafts[token]?.takeIf { it.nativeDesign }) { "This KWGT design draft has expired." }
        val archive = draft.target?.archive ?: return null
        return withContext(Dispatchers.IO) { KwgtDraft.designFromArchive(archive) }
    }

    suspend fun handle(args: List<String>, nativeDesign: Boolean = false, preset: ByteArray? = null): Answer {
        val command = args.firstOrNull()
        val token = args.getOrNull(1)
        when (command) {
            "capabilities" -> return if (args.size == 1) capabilities() else Answer.Usage(KWGT_USAGE)
            "pages" -> return if (args.size == 1) pages() else Answer.Usage(KWGT_USAGE)
            "capture" -> {
                val request = KwgtCaptureRequest.parse(args.drop(1)) ?: return Answer.Usage(KWGT_CAPTURE_USAGE)
                return captureFromBridge(request)
            }
            "inspect", "preview", "probe" -> {
                val id = token?.toIntOrNull()?.takeIf { it > 0 }
                if (args.size != 2 || id == null) return Answer.Usage(KWGT_USAGE)
                return when (command) {
                    "inspect" -> inspect(id, requireBound = !nativeDesign)
                    "preview" -> preview(id)
                    else -> liveProbe(id)
                }
            }
            "begin" -> return if (args.size <= 2) beginFromBridge(token ?: "current", nativeDesign) else Answer.Usage(KWGT_USAGE)
            "edit" -> return if (args.size == 2) editFromBridge(token, nativeDesign) else Answer.Usage(KWGT_USAGE)
        }
        if (token == null || command !in setOf("apply", "apps", "check", "check-free", "layout", "apply-free", "layout-free")) return Answer.Usage(KWGT_USAGE)
        val draft = drafts[token] ?: return Answer.Denied("use omalauncher kwgt begin <page or face.owl> or kwgt edit <id> to start a draft in this session")
        if (draft.nativeDesign != nativeDesign) return Answer.Denied("this draft belongs to another editing session")
        if (nativeDesign && !draftPageAvailable(draft)) return Answer.Error("the screen or target page of this KWGT draft changed")
        if (nativeDesign && command in setOf("apply", "apply-free", "check", "check-free") && (preset == null || preset.size !in 1..256 * 1024)) {
            return Answer.Usage("supply a staged native KWGT design")
        }
        if (command == "apps") return if (args.size == 3 && args[2].isNotBlank()) apps(args[2]) else Answer.Usage(KWGT_USAGE)
        if (command == "apply-free" || command == "layout-free" || command == "check-free") {
            val frame = FaceFrame.parse(args.drop(2)) ?: return Answer.Usage("use <width> <height> <left> <top>, for example 80% 88dp center bottom-16dp")
            if (running != null) return Answer.Error("another KWGT change is still running; try again when it finishes")
            if (draft.session.face == null) return Answer.Error("free placement is only available on a full-screen OWL face")
            if (command == "check-free") {
                if (draft.target != null) return Answer.Usage("check without placement dimensions to verify a preset edit for an existing widget")
                return checkDraft(draft, preset, 2, 1, frame = frame)
            }
            if (command == "layout-free") return relayout(draft, 2, 1, null, frame)
            draft.target?.let { return replayFreePlacement(draft, it, frame, preset) }
            return install(draft, 2, 1, null, frame, preset)
        }
        val width = args.getOrNull(2)?.toIntOrNull()
        val height = args.getOrNull(3)?.toIntOrNull()
        val x = args.getOrNull(4)?.toIntOrNull()
        val y = args.getOrNull(5)?.toIntOrNull()
        val origin = if (x != null && y != null) x to y else null
        if (args.size !in setOf(2, 4, 6) || (args.size > 2 && (width == null || height == null || width < 1 || height < 1)) ||
            (args.size == 6 && origin == null)
        ) return Answer.Usage(KWGT_USAGE)
        if (running != null) return Answer.Error("another KWGT change is still running; try again when it finishes")
        if (command == "check") {
            if (draft.target != null && width != null) return Answer.Usage("check without placement dimensions to verify a preset edit for an existing widget")
            return checkDraft(draft, preset, width, height, origin)
        }
        if (command == "layout") {
            if (width == null || height == null || origin == null) return Answer.Usage(KWGT_USAGE)
            return relayout(draft, width, height, origin)
        }
        draft.target?.let { target ->
            val current = placement(draft, target.id) ?: return Answer.Error("the widget from this draft was removed")
            val cell = layout.cell(current.key, draft.screen)
            if ((width != null && height != null && current.size != (width to height)) || (origin != null && origin != cell?.let { it.x to it.y })) {
                return Answer.Usage("apply without dimensions to edit the preset; use kwgt layout <draft-id> <columns> <rows> <x> <y> to move or resize it")
            }
            return update(draft, target, preset)
        }
        if (width == null || height == null) return Answer.Usage("include <columns> <rows> to place a new KWGT widget")
        return install(draft, width, height, origin, preset = preset)
    }

    internal fun hostFace(id: Int): String? = locatedWidget(id)?.face

    private fun locatedWidget(id: Int): KwgtPlacementIdentity? {
        if (!widgets.home.acceptsPlacements) return null
        val screen = layout.screen
        val item = widgets.androidWidgets.onGrid(screen).singleOrNull { it.id == id && it.provider == PROVIDER } ?: return null
        val face = layout.owner(widgets.itemsByPageOn(screen)[item.page].orEmpty(), screen)?.key
        return KwgtPlacementIdentity(id, screen, item.page, face, item.label)
    }

    private fun infoAuthority() = listOf(AUTHORITY, "org.kustom.kwgt.content").firstOrNull {
        context.packageManager.resolveContentProvider(it, 0)?.packageName == PACKAGE
    }

    fun noteCaptureOrigin(activity: Activity) {
        captureOrigin = WeakReference(activity)
    }

    private suspend fun captureFromBridge(request: KwgtCaptureRequest): Answer = try {
        Answer.Ok(capture(request, exportToArch = true).report())
    } catch (e: KwgtCaptureProblem) {
        Answer.Error("${e.reason}: ${e.message}")
    } catch (e: IOException) {
        Log.w(TAG, "could not export live launcher frames", e)
        Answer.Error("storage_unavailable: could not write the launcher capture to Arch")
    }

    suspend fun capture(request: KwgtCaptureRequest, exportToArch: Boolean = false, explicitOrigin: Activity? = null): KwgtCapture {
        if (running != null) throw KwgtCaptureProblem("busy", "another KWGT operation is running")
        val fromHome = catalog.homeFrames.homeFocused()
        val origin = if (fromHome) null else explicitOrigin ?: captureOrigin?.get()?.takeIf(Activity::hasWindowFocus)
        val directory = if (exportToArch) runtime.proot.runtimeDir else context.noBackupFilesDir
        val task = if (origin != null && !origin.isFinishing && !origin.isDestroyed) origin.taskId else null
        val openHome = !fromHome
        var before: KwgtCapturePage? = null
        var selected: KwgtCapturePage? = null
        var afterPage: Int? = null
        running = "capture"
        fun visibleHome() = if (catalog.homeFrames.homeFocused()) widgets.captureHome?.invoke() else null
        try {
            if (openHome && runCatching { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) {
                throw KwgtCaptureProblem("home_not_visible", "open Omalauncher Home and retry")
            }
            val initial = withTimeoutOrNull(5_000L) {
                var now = visibleHome()
                while (now == null) {
                    delay(80)
                    now = visibleHome()
                }
                now
            } ?: throw KwgtCaptureProblem("home_not_visible", "open an unobstructed Omalauncher Home page and retry; Android did not show the launcher")
            before = initial
            val screen = initial.screen
            val id = (request.target as? KwgtCaptureTarget.Widget)?.id
            val widget = id?.let { locatedWidget(it)?.takeIf { w -> w.screen == screen && bound(it) } }
            val page = when (val target = request.target) {
                KwgtCaptureTarget.Current -> initial.pages.first()
                is KwgtCaptureTarget.Page -> target.number.takeIf { it in widgets.pages || it in initial.pages }
                is KwgtCaptureTarget.Face -> facePage(screen, target.name)
                is KwgtCaptureTarget.Widget -> widget?.page
            } ?: throw KwgtCaptureProblem("target_not_found", "the requested widget or page is not on the active screen; run omalauncher kwgt pages")
            val face = layout.owner(widgets.itemsByPageOn(screen)[page].orEmpty(), screen)?.key
            if (page !in initial.pages) {
                val navigate = widgets.launcherAction ?: throw KwgtCaptureProblem("home_not_visible", "launcher navigation is not ready")
                afterPage = page
                navigate("page:$page")
            }
            val home = withTimeoutOrNull(4_000L) {
                var now = visibleHome()
                while (now == null || now.screen != screen || page !in now.pages) {
                    delay(70)
                    now = visibleHome()
                }
                now
            } ?: throw KwgtCaptureProblem("page_not_visible", "the requested page did not settle on this launcher screen")
            selected = home
            fun currentRegion(): KwgtHomeFrames.Region? {
                if (visibleHome() != home ||
                    layout.owner(widgets.itemsByPageOn(screen)[page].orEmpty(), screen)?.key != face ||
                    id != null && locatedWidget(id) != widget
                ) return null
                return catalog.homeFrames.captureRegion(id?.let(catalog::liveWidget), widgetRequired = id != null)
            }
            val region = withTimeoutOrNull(2_000L) {
                var now = currentRegion()
                while (now == null && visibleHome() == home) {
                    delay(70)
                    now = currentRegion()
                }
                now
            } ?: throw KwgtCaptureProblem("widget_not_visible", "the requested launcher surface is not fully visible")
            val wallpaperOutsideWindow = runtime.themes.liveWallpaperActive
            val (samples, images) = captureKwgtImages(catalog.homeFrames, region, request.series, directory) {
                currentRegion() == region && runtime.themes.liveWallpaperActive == wallpaperOutsideWindow
            }
            return KwgtCapture(request, screen, page, home.pages, id, face, wallpaperOutsideWindow, samples, images)
        } finally {
            withContext(NonCancellable) {
                try {
                    val now = visibleHome()
                    val old = before
                    val requested = afterPage
                    val stillOnCapture = now != null && (now == selected ||
                        (old != null && now.screen == old.screen && (now == old || requested != null && requested in now.pages)))
                    if (stillOnCapture && old != null && requested != null && now != old && old.pages.first() in widgets.pages) {
                        widgets.launcherAction?.invoke("page:${old.pages.first()}")
                        withTimeoutOrNull(2_000L) {
                            while (visibleHome() != old && catalog.homeFrames.homeFocused()) delay(60)
                        }
                    }
                    if (stillOnCapture && task != null && origin != null && !origin.isFinishing && !origin.isDestroyed &&
                        catalog.homeFrames.homeFocused()
                    ) {
                        runCatching {
                            context.getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                                val info = it.taskInfo ?: return@firstOrNull false
                                info.taskId == task && info.topActivity?.className == origin.javaClass.name
                            }?.moveToFront()
                        }
                    }
                } finally {
                    running = null
                }
            }
        }
    }

    private suspend fun liveProbe(id: Int): Answer {
        if (running != null) return Answer.Error("another KWGT change is still running; try again when it finishes")
        val version = versionCode() ?: return Answer.Error("this KWGT installation does not expose the preset loader")
        if (!bound(id)) return Answer.Error("the requested ID is not a bound KWGT widget in this profile")
        val previousPage = widgets.activePage
        val target = locatedWidget(id)
        running = "probe-$id"
        try {
            val pending = withContext(Dispatchers.IO) { revisions.hasProbe(id) }
            if (pending) {
                val restored = safeProbeRestore(id, version)
                return probeReport(id, emptyList(), restored, false, if (restored) null else "restoration_pending", recoveryOnly = true)
            }
            if (target == null) return Answer.Error("the requested KWGT widget is not on the active launcher screen")
            return runLiveProbe(target, version)
        } finally {
            if (target != null && catalog.homeFrames.homeFocused() && layout.screen == target.screen && widgets.activePage == target.page &&
                previousPage != target.page && previousPage in widgets.pages
            ) widgets.launcherAction?.invoke("page:$previousPage")
            running = null
        }
    }

    suspend fun recoverLiveProbes() {
        if (running != null) return
        val pending = withContext(Dispatchers.IO) { revisions.probeIds() }
        if (pending.isEmpty() || running != null) return
        val version = versionCode() ?: return
        running = "probe-recovery"
        try {
            for (id in pending) if (bound(id)) safeProbeRestore(id, version)
        } finally {
            running = null
        }
    }

    private suspend fun runLiveProbe(target: KwgtPlacementIdentity, version: Int): Answer {
        val id = target.id
        val original = activeArchive(id) ?: return Answer.Error("KWGT did not confirm an Omalauncher preset that can be restored for this ID")
        if (!showProbeHome(target)) return probeReport(id, emptyList(), true, false, "home_widget_not_visible")
        val probe = KwgtLiveProbe("p" + UUID.randomUUID().toString().take(8))
        val candidate = newArchive(id)
        var frames = emptyList<KwgtProbeFrame>()
        var presetRestored = false
        var restoreFrame = false
        var failure: String? = null
        try {
            val originalTitle = withContext(Dispatchers.IO) { KwgtDraft.archiveTitle(original) }
            val marker = withContext(Dispatchers.IO) {
                val draft = probe.preset(KwgtDraft.designFromArchive(original)).toString().toByteArray()
                val design = candidate.outputStream().use { KwgtDraft.packNative(original, draft, it, candidate.name) }
                KwgtDraft.revisionTitle(design.title, candidate.name)
            }
            if (status(id)?.matches(originalTitle) != true || target != locatedWidget(id) || !bound(id)) {
                failure = "original_changed"
            } else {
                val boot = bootCount()
                withContext(Dispatchers.IO) { revisions.stageProbe(original, candidate, marker, boot) }
                fire(id, candidate.name, version)
                if (awaitStatus(id, 22_000L) { it.matches(marker) } == null) {
                    failure = "test_preset_not_confirmed"
                } else {
                    frames = probe.verify(
                        send = { frame -> probe.signal(frame).send(context) },
                        observe = { expected -> awaitProbeFrame(target, 7_000L) { kwgtProbeMarker(it) == expected } },
                    )
                    if (frames.size < KwgtProbeFrame.entries.size) failure = if (frames.isEmpty()) "baseline_not_visible" else "signal_not_visible"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not run KWGT live signal probe", e)
            failure = "probe_failed"
        } finally {
            withContext(NonCancellable) {
                val staged = withContext(Dispatchers.IO) { revisions.hasProbe(id) }
                if (staged) {
                    presetRestored = safeProbeRestore(id, version)
                    if (presetRestored && frames.isNotEmpty()) {
                        restoreFrame = awaitProbeFrame(target, 4_000L) { kwgtProbeMarkers(it).isEmpty() }
                    }
                } else {
                    withContext(Dispatchers.IO) { candidate.delete() }
                    presetRestored = true
                }
            }
        }
        if (!presetRestored) failure = "restoration_pending"
        else if (failure == null && !restoreFrame) failure = "restored_frame_not_visible"
        return probeReport(id, frames, presetRestored, restoreFrame, failure)
    }

    private suspend fun showProbeHome(target: KwgtPlacementIdentity): Boolean {
        if (!catalog.homeFrames.homeFocused()) {
            runCatching { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { return false }
        }
        return withTimeoutOrNull(7_000L) {
            while (!catalog.homeFrames.homeFocused() || widgets.launcherAction == null) delay(100)
            if (locatedWidget(target.id) != target) return@withTimeoutOrNull false
            widgets.launcherAction?.invoke("page:${target.page}")
            while (locatedWidget(target.id) == target) {
                if (catalog.homeFrames.ready(catalog.liveWidget(target.id))) return@withTimeoutOrNull true
                delay(120)
            }
            false
        } == true
    }

    private suspend fun awaitProbeFrame(target: KwgtPlacementIdentity, timeout: Long, matches: (IntArray) -> Boolean): Boolean =
        withTimeoutOrNull(timeout) {
            while (locatedWidget(target.id) == target && catalog.homeFrames.homeFocused()) {
                val pixels = catalog.homeFrames.pixels(catalog.liveWidget(target.id))
                if (pixels != null && matches(pixels)) return@withTimeoutOrNull true
                delay(250)
            }
            false
        } == true

    private suspend fun safeProbeRestore(id: Int, version: Int): Boolean {
        return try {
            val original = withContext(Dispatchers.IO) { revisions.probeOriginal(id) } ?: return false
            val title = withContext(Dispatchers.IO) { KwgtDraft.archiveTitle(original) }
            val boot = bootCount()
            suspend fun plan(state: KwgtWidgetState?) = withContext(Dispatchers.IO) { revisions.probeRollback(id, title, state, boot) }
            val next = withTimeoutOrNull(6_000L) {
                var action = plan(status(id))
                while (action == KwgtProbeRollback.Waiting) {
                    delay(400)
                    action = plan(status(id))
                }
                action
            }
            when (next) {
                KwgtProbeRollback.Restored -> true
                is KwgtProbeRollback.Reload -> {
                    if (!bound(id)) return false
                    fire(id, next.archive.name, version)
                    val observed = awaitStatus(id, 22_000L) { it.matches(title) }
                    observed != null && plan(observed) == KwgtProbeRollback.Restored
                }
                else -> false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not restore the preset after a KWGT signal probe", e)
            false
        }
    }

    private suspend fun probeReport(
        id: Int, frames: List<KwgtProbeFrame>, presetRestored: Boolean, restoreFrame: Boolean, failure: String?,
        recoveryOnly: Boolean = false,
    ): Answer {
        val root = if (failure != null) kwgtProbeRootDiagnostic(context) else null
        return Answer.Ok(Obj(buildMap {
            put("id", number(id))
            put("operation", Str(if (recoveryOnly) "live-probe-recovery" else "live-signal-probe"))
            put("passed", bool(!recoveryOnly && failure == null && restoreFrame))
            put("observedHomeFrames", Lst(frames.map { Str(it.label) }))
            put("presetRestored", bool(presetRestored))
            put("restoredHomeFrameObserved", bool(restoreFrame))
            if (failure != null) {
                put("failure", Str(failure))
                put("homeWindowFocused", bool(catalog.homeFrames.homeFocused()))
                put("widgetReadyForCapture", bool(catalog.homeFrames.ready(catalog.liveWidget(id))))
            }
            root?.let { put("rootHelper", it) }
        }))
    }

    private suspend fun capabilities(): Answer {
        val homeLayoutReady = widgets.home.acceptsPlacements
        return withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val packages = KustomProduct.entries.associateWith { product ->
                try {
                    val info = pm.getPackageInfo(product.packageName, 0)
                    KustomInstallation(
                        when (info.applicationInfo?.enabled) {
                            true -> KustomPackageState.ENABLED
                            false -> KustomPackageState.DISABLED
                            null -> KustomPackageState.UNKNOWN
                        },
                        info.versionName, info.longVersionCode,
                    )
                } catch (_: PackageManager.NameNotFoundException) {
                    KustomInstallation(KustomPackageState.NOT_FOUND)
                } catch (_: RuntimeException) {
                    KustomInstallation(KustomPackageState.UNKNOWN)
                }
            }
            Answer.Ok(kustomCapabilitiesReport(packages, KustomWidgetCapabilities(
                homeProvider = catalog.resolve(PROVIDER) != null,
                presetLoader = versionCode() != null,
                infoAuthority = runCatching { infoAuthority() }.getOrNull(),
                homeLayoutReady = homeLayoutReady,
                notificationListenerListed = kwgtNotificationListenerListed(runCatching {
                    Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                }.getOrNull()),
            )))
        }
    }

    private suspend fun inspect(id: Int, requireBound: Boolean): Answer {
        val widget = locatedWidget(id) ?: return Answer.Error("KWGT ID $id was not found on the active screen or Home is still loading")
        val isBound = bound(id)
        if (!isBound && requireBound) return Answer.Error("the KWGT widget is no longer bound in this profile")
        val state = if (!isBound) null else try {
            infoAuthority()?.let { status(id, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: KwgtStatusQuery.Busy) {
            null
        } catch (_: KwgtStatusQuery.TimedOut) {
            null
        } catch (_: Exception) {
            return Answer.Error("Kustom could not read this widget’s status. Use kwgt pages to check its home placement.")
        }
        val report = withContext(Dispatchers.IO) {
            widget.report(isBound, state, if (state?.configured == true && !state.title.isNullOrBlank()) archives() else emptyList())
        }
        if (widget != locatedWidget(id) || bound(id) != isBound) return Answer.Error("the widget or active screen changed during inspection; refresh launcher_state")
        val item = widgets.androidWidgets.onGrid(widget.screen).singleOrNull { it.id == id && it.provider == PROVIDER }
            ?: return Answer.Error("the widget is no longer on the active screen")
        return Answer.Ok(Obj(placementFields(item, widget.screen, "inspected").fields + report.fields))
    }

    private fun previewStatus(id: Int, reason: String) = Answer.Ok(Obj(mapOf(
        "id" to number(id), "previewStatus" to Str(reason), "pixelRevisionVerified" to bool(false),
    )))

    private suspend fun preview(id: Int): Answer {
        val widget = locatedWidget(id) ?: return Answer.Error("KWGT ID $id was not found on the active screen or Home is still loading")
        if (!bound(id)) return Answer.Error("the KWGT widget is no longer bound in this profile")
        if (previewBusy) return previewStatus(id, "busy")
        val authority = infoAuthority() ?: return previewStatus(id, "provider_unavailable")
        previewBusy = true
        var published: File? = null
        var accepted = false
        try {
            val state = status(id, authority) ?: return previewStatus(id, "provider_unavailable")
            if (!state.configured) return previewStatus(id, "not_configured")
            val preset = withContext(Dispatchers.IO) { confirmedPreviewPreset(id, state, archives()) }
                ?: return previewStatus(id, "unverified_preset")
            val image = previewQuery.read { signal ->
                val uri = Uri.parse("content://$authority/kwgt/$id/png")
                val fd = context.contentResolver.openFileDescriptor(uri, "r", signal) ?: throw KwgtPreviewProblem("unavailable")
                ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                    signal.throwIfCanceled()
                    if (!OsConstants.S_ISREG(Os.fstat(fd.fileDescriptor).st_mode)) throw KwgtPreviewProblem("unsupported_stream")
                    val png = readKwgtPreview(input, fd.statSize)
                    val bitmap = BitmapFactory.decodeByteArray(png.bytes, 0, png.bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 })
                        ?: throw KwgtPreviewProblem("invalid_png")
                    bitmap.recycle()
                    signal.throwIfCanceled()
                    png
                }
            }
            if (locatedWidget(id) != widget || !bound(id) || infoAuthority() != authority || status(id, authority) != state) return previewStatus(id, "changed")
            if (withContext(Dispatchers.IO) { confirmedPreviewPreset(id, state, archives()) } != preset) return previewStatus(id, "changed")
            val hash = withContext(Dispatchers.IO) {
                val digest = sha256Hex(image.bytes)
                published = previewFiles.publish(id, image)
                digest
            }
            if (locatedWidget(id) != widget || !bound(id)) return previewStatus(id, "changed")
            val result = Answer.Ok(Obj(mapOf(
                "id" to number(id), "screen" to Str(widget.screen.key), "page" to number(widget.page), "face" to (widget.face?.let(::Str) ?: Null),
                "previewStatus" to Str("available"), "source" to Str("kustom_provider"), "confirmedPresetTitle" to Str(preset.label),
                "kwgtReportedTitle" to Str(preset.marker), "pixelRevisionVerified" to bool(false),
                "path" to Str("${Proot.GUEST_RUNTIME_DIR}/${requireNotNull(published).name}"), "sha256" to Str(hash),
                "widthPx" to number(image.width), "heightPx" to number(image.height), "bytes" to number(image.bytes.size),
            )))
            accepted = true
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: KwgtPreviewProblem) {
            return previewStatus(id, e.status)
        } catch (_: KwgtStatusQuery.Busy) {
            return previewStatus(id, "busy")
        } catch (_: KwgtStatusQuery.TimedOut) {
            return previewStatus(id, "timed_out")
        } catch (_: Exception) {
            return previewStatus(id, "unavailable")
        } finally {
            try {
                if (!accepted) published?.let { file -> withContext(NonCancellable + Dispatchers.IO) { previewFiles.discard(file) } }
            } finally {
                previewBusy = false
            }
        }
    }

    private fun pages(): Answer {
        if (!widgets.home.acceptsPlacements) return Answer.Error("the home layout isn't ready; wait for Omalauncher or check layout.toml")
        val screen = layout.screen
        val pages = widgets.itemsByPageOn(screen).toSortedMap()
        val usedStudioPages = Screen.entries.flatMap { widgets.itemsByPageOn(it).keys } +
            widgets.specs.filter { it.isFace }.map { it.program?.page ?: FACE_PAGE }
        val faceMetrics = layout.measured(face = true)?.withUsedRows(layout.usedRows(pages.values.flatten(), screen))
        return Answer.Ok(Obj(mapOf(
            "screen" to Str(screen.key),
            "currentPage" to number(widgets.activePage),
            "newFacePage" to number(widgets.newFacePage()),
            "newStudioFacePage" to (kwgtStudioFacePage(usedStudioPages)?.let(::number) ?: Null),
            "newGridPage" to number(newGridPage(pages)),
            "pages" to Lst(pages.map { (page, items) ->
                val face = layout.owner(items, screen)?.key
                val metrics = if (face == null) layout.measured(face = false) else faceMetrics
                val displayed = if (face != null && faceMetrics != null) {
                    layout.displayedFaceFrames(items, faceMetrics).associate { (item, rect) -> item.key to rect }
                } else emptyMap()
                Obj(buildMap {
                    put("page", number(page))
                    if (face != null) put("face", Str(face))
                    if (metrics != null) {
                        put("columns", number(metrics.columns))
                        put("rows", number(metrics.rows))
                        put("turned", bool(metrics.turned))
                        metrics.viewport?.let { put("viewportDp", viewportFields(it)) }
                    }
                    put("kwgt", Lst(items.filterIsInstance<AndroidWidget>().filter { it.provider == PROVIDER }.map { widget ->
                        Obj(buildMap {
                            put("id", number(widget.id))
                            put("title", Str(widget.label))
                            layout.cell(widget.key, screen)?.let { putAll(cellFields(it)) }
                            layout.faceFrame(widget.key, screen)?.let { put("frame", frameFields(it, metrics, displayed[widget.key])) }
                        })
                    }))
                    put("occupied", Lst(items.mapNotNull { item ->
                        if (item.isFace || (face != null && !item.isFaceLayer)) null
                        else layout.faceFrame(item.key, screen)?.let { Obj(mapOf("key" to Str(item.key), "frame" to frameFields(it, metrics, displayed[item.key]))) }
                            ?: layout.cell(item.key, screen)?.let { cell -> Obj(cellFields(cell) + ("key" to Str(item.key))) }
                    }))
                })
            }),
        )))
    }

    private suspend fun beginFromBridge(target: String, nativeDesign: Boolean): Answer {
        if (!available()) return Answer.Error("install or re-enable Kustom Widget (KWGT) in the same Android profile")
        val session = if (target.endsWith(".owl", ignoreCase = true)) withTimeoutOrNull(5_000L) {
            var ready: Session?
            do {
                ready = begin(target, remote = true, nativeDesign = nativeDesign)
                if (ready == null) delay(150)
            } while (ready == null)
            ready
        } else begin(target, remote = true, nativeDesign = nativeDesign)
        return if (session != null) draftAnswer(session) else Answer.Error("the target page isn’t ready; use kwgt pages, and wait for a new OWL face to load before beginning")
    }

    private suspend fun editFromBridge(value: String?, nativeDesign: Boolean): Answer {
        val id = value?.toIntOrNull()?.takeIf { it > 0 } ?: return Answer.Usage(KWGT_USAGE)
        if (!widgets.home.acceptsPlacements) return Answer.Error("the home layout isn't ready")
        val widget = widgets.itemsByPageOn(layout.screen).values.flatten().filterIsInstance<AndroidWidget>().firstOrNull { it.id == id }
            ?: return Answer.Error("no such widget on this screen")
        val draft = beginEdit(widget, remote = true, nativeDesign = nativeDesign) ?: return Answer.Error("no confirmed Omalauncher KWGT preset to edit for that widget")
        return draftAnswer(draft)
    }

    private fun draftAnswer(session: Session) = Answer.Ok(Obj(buildMap {
        put("draftId", Str(session.token))
        put("draftDir", Str("${Proot.GUEST_HOME}/${KwgtDraft.GUEST_DIR}/drafts/${session.token}"))
        put("screen", Str(drafts[session.token]?.screen?.key ?: layout.screen.key))
        put("page", number(session.page))
        put("columns", number(session.columns))
        put("rows", number(session.rows))
        drafts[session.token]?.let {
            put("turned", bool(it.metrics.turned))
            it.metrics.viewport?.let { area -> put("viewportDp", viewportFields(area)) }
        }
        session.face?.let { put("face", Str(it)) }
        session.seedPath?.let { put("seedDir", Str(it)) }
    }))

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

    private suspend fun install(draft: Draft, width: Int, height: Int, origin: Pair<Int, Int>?, frame: FaceFrame? = null, preset: ByteArray? = null): Answer {
        val info = catalog.resolve(PROVIDER) ?: return Answer.Error("install or re-enable Kustom Widget (KWGT) in the same Android profile")
        val version = versionCode() ?: return Answer.Error("this version of KWGT does not expose its external preset loader")
        if (spot(draft, width, height, origin, frame = frame) == null) return noRoom(draft, width, height, frame)
        val token = draft.session.token
        running = token
        var id = AppWidgetManager.INVALID_APPWIDGET_ID
        var archive: File? = null
        var installed = false
        try {
            id = catalog.reserve(token)
            if (id <= 0) return Answer.Error("Android could not reserve an app widget ID")
            val ready = newArchive(id).also { archive = it }
            val title = pack(draft, ready, preset)
            if (!catalog.bind(id, info) && !bound(id) && !askToBind(id, info, draft.remote)) {
                return Answer.Denied("Android did not allow the bind. If Omalauncher shows a widget permission notification, tap it. If notifications are disabled, keep Home visible when retrying from this same session")
            }
            if (!bound(id)) return Answer.Error("Android did not bind the requested KWGT widget")
            val destination = spot(draft, width, height, origin, frame = frame) ?: return noRoom(draft, width, height, frame)
            updateSize(id, destination)
            if (awaitStatus(id, 12_000L) { true } == null) return Answer.Error("KWGT did not register the new Android widget ID; check that KWGT has completed its first-run setup")
            fire(id, ready.name, version)
            val marker = KwgtDraft.revisionTitle(title, ready.name)
            if (awaitStatus(id, 22_000L) { it.matches(marker) } == null) {
                return Answer.Error("KWGT did not confirm the preset '$title'. Check that KWGT Pro is active and correct preset.json before retrying")
            }
            if (!bound(id)) return Answer.Error("the KWGT binding was removed while the preset was loading")
            val final = spot(draft, width, height, origin, frame = frame) ?: return noRoom(draft, width, height, frame)
            if (final.rect != null && final.rect != destination.rect) updateSize(id, final)
            val otherFaces = draft.session.face?.let { face ->
                Screen.entries.filter { it != Screen.MAIN && it != draft.screen && layout.has(it) }.associateWith { facePage(it, face) }
            }.orEmpty()
            val widget = AndroidWidget(id, final.page, info.provider, title, width to height, 1 to 1,
                faceLayer = draft.session.face != null, hiddenLayerScreens = otherFaces.filterValues { it == null }.keys)
            storeSpot(widget, final, draft.screen)
            if (!widgets.androidWidgets.add(widget, draft.screen, mainPage = final.mainPage, otherPages = otherFaces.mapNotNull { (screen, page) -> page?.let { screen to it } }.toMap())) {
                layout.clearCell(widget.key, draft.screen)
                layout.setFaceFrame(widget.key, null, draft.screen)
                return Answer.Error("could not save the widget on the home screen")
            }
            installed = true
            draft.target = Target(id, ready, firstFrame = frame?.let { KwgtPlacedFrame(final.page, it) })
            layout.save()
            return success(widget, draft.screen, "placed")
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

    private suspend fun replayFreePlacement(draft: Draft, target: Target, frame: FaceFrame, preset: ByteArray?): Answer {
        val id = target.id
        val notReplay = Answer.Usage("this draft refers to existing widget $id; use kwgt layout-free to move or resize it, and kwgt apply without dimensions to edit its preset")
        val face = draft.session.face ?: return notReplay
        running = draft.session.token
        val candidate = File(context.cacheDir, "$id-${UUID.randomUUID()}.kwgt")
        try {
            fun currentFrame(): KwgtPlacedFrame? {
                val widget = placement(draft, id) ?: return null
                if (!bound(id) || facePage(draft.screen, face) != widget.page) return null
                return layout.faceFrame(widget.key, draft.screen)?.let { KwgtPlacedFrame(widget.page, it) }
            }
            val confirmed = confirmsKwgtFreeReplay(target.firstFrame, frame, ::currentFrame) {
                pack(draft, candidate, preset)
                val observed = status(id)
                withContext(Dispatchers.IO) {
                    revisions.reconcile(id, observed, retireUnfetched = false) &&
                        activeKwgtArchive(archives(), id, observed) == target.archive && KwgtDraft.sameContent(target.archive, candidate)
                }
            }
            if (!confirmed) return notReplay
            val current = placement(draft, id) ?: return Answer.Error("the widget from this draft was removed")
            return success(current, draft.screen, "placed")
        } finally {
            candidate.delete()
            running = null
        }
    }

    private suspend fun update(draft: Draft, target: Target, preset: ByteArray?): Answer {
        val id = target.id
        val version = versionCode() ?: return Answer.Error("this version of KWGT does not expose its external preset loader")
        if (!bound(id)) return Answer.Error("the original KWGT widget is no longer bound")
        running = draft.session.token
        var archive: File? = null
        var staging = false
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
            target.awaiting = null
            val previousMarker = requireNotNull(observed?.title)
            if (!bound(id) || placement(draft, id)?.provider != PROVIDER) return Answer.Error("the original KWGT widget was removed")
            if (!widgets.androidWidgets.rename(id, KwgtDraft.displayTitle(previousMarker, previous.name))) {
                return Answer.Error("KWGT confirmed the revision, but Omalauncher could not save its title")
            }
            val next = newArchive(id).also { archive = it }
            val title = pack(draft, next, preset)
            val unchanged = withContext(Dispatchers.IO) { KwgtDraft.sameContent(previous, next) }
            if (unchanged) {
                if (status(id)?.matches(previousMarker) != true) return Answer.Error("the widget was changed in another edit; reopen Edit on that widget to read the current preset")
                return confirmedUpdate(draft, id, title)
            }
            val marker = KwgtDraft.revisionTitle(title, next.name)
            if (!bound(id) || placement(draft, id) == null) return Answer.Error("the original KWGT widget was removed")
            staging = true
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
            target.archive = next
            target.awaiting = null
            withContext(Dispatchers.IO) { revisions.reconcile(id, confirmed, retireUnfetched = false) }
            return confirmedUpdate(draft, id, title)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not update KWGT preset", e)
            return Answer.Error(e.message ?: "could not update the KWGT widget")
        } finally {
            try {
                if (!sent) {
                    if (staging) withContext(Dispatchers.IO + NonCancellable) {
                        runCatching { revisions.reconcile(id, null, retireUnfetched = true) }
                            .onFailure { Log.w(TAG, "could not retire an unsent KWGT revision", it) }
                    }
                    archive?.delete()
                }
            } finally {
                running = null
            }
        }
    }

    private fun confirmedUpdate(draft: Draft, id: Int, title: String): Answer {
        if (!bound(id)) return Answer.Error("the KWGT widget was removed while the revision was loading")
        val current = placement(draft, id)?.takeIf { it.provider == PROVIDER } ?: return Answer.Error("the KWGT widget no longer has a home placement")
        if (!widgets.androidWidgets.rename(id, title)) return Answer.Error("KWGT confirmed the revision, but Omalauncher could not save its title")
        return success(current.copy(label = title), draft.screen, "updated")
    }

    private fun placement(draft: Draft, id: Int): AndroidWidget? {
        val item = widgets.androidWidgets.onGrid(draft.screen).firstOrNull { it.id == id } ?: return null
        if (draft.nativeDesign && (item.page != draft.session.page || !draftPageAvailable(draft))) return null
        val size = layout.cell(item.key, draft.screen)?.let { it.w to it.h } ?: item.size
        return item.copy(size = size)
    }

    private fun relayout(draft: Draft, width: Int, height: Int, origin: Pair<Int, Int>?, frame: FaceFrame? = null): Answer {
        val id = draft.target?.id ?: return Answer.Error("apply this draft before changing its placement")
        val widget = placement(draft, id) ?: return Answer.Error("the widget from this draft was removed")
        if (!bound(id)) return Answer.Error("the original KWGT widget is no longer bound")
        val page = widgets.itemsByPageOn(draft.screen)[widget.page].orEmpty()
        val face = layout.owner(page, draft.screen)?.key
        if (frame != null && (face == null || face != draft.session.face)) return Answer.Error("the original full-screen OWL face isn't available")
        if (face != null && !widget.faceLayer) return Answer.Error("this widget is not an overlay on that page")
        val metrics = layout.measured(face != null)?.takeIf { it.screen == draft.screen } ?: draft.metrics
        val current = draft.copy(session = draft.session.copy(page = widget.page, face = face), metrics = metrics)
        val where = spot(current, width, height, origin, exceptId = id, frame = frame) ?: return noRoom(current, width, height, frame)
        storeSpot(widget, where, draft.screen)
        layout.save()
        return success(widget.copy(size = width to height), draft.screen, "layout-updated")
    }

    private fun storeSpot(widget: AndroidWidget, spot: Spot, screen: Screen) {
        val cell = spot.cell
        if (cell != null) layout.set(widget.key, cell, screen) else layout.setFaceFrame(widget.key, requireNotNull(spot.frame), screen)
    }

    private fun archives() = presetDirectory(context).listFiles().orEmpty().toList()

    private suspend fun activeArchive(id: Int): File? {
        if (withContext(Dispatchers.IO) { revisions.hasProbe(id) }) return null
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

    private fun draftPageAvailable(draft: Draft): Boolean {
        if (layout.screen != draft.screen || !widgets.home.acceptsPlacements) return false
        val pages = widgets.itemsByPageOn(draft.screen)
        val items = pages[draft.session.page] ?: return draft.emptyPage && draft.session.face == null && draft.session.page == newGridPage(pages)
        if (draft.emptyPage && draft.target == null) return false
        return layout.owner(items, draft.screen)?.key == draft.session.face
    }

    private suspend fun checkDraft(
        draft: Draft,
        preset: ByteArray?,
        width: Int?,
        height: Int?,
        origin: Pair<Int, Int>? = null,
        frame: FaceFrame? = null,
    ): Answer {
        val token = draft.session.token
        val targetId = draft.target?.id
        running = token
        try {
            if (!available()) return Answer.Error("Kustom Widget's preset loader or home provider is unavailable in this Android profile")
            val design = withContext(Dispatchers.IO) {
                val archiveName = "${targetId ?: 1}-00000000-0000-0000-0000-000000000000.kwgt"
                packDraft(draft, preset, DiscardOutput, archiveName)
            }
            if (!draftPageAvailable(draft)) return Answer.Error("the screen or target page of this KWGT draft changed; refresh kwgt pages")
            val current = targetId?.let { id ->
                placement(draft, id)?.takeIf { it.page == draft.session.page && it.provider == PROVIDER && bound(id) }
                    ?: return Answer.Error("the original KWGT widget is no longer bound on the draft's page")
            }
            val where = if (width != null && height != null) {
                spot(draft, width, height, origin, frame = frame) ?: return noRoom(draft, width, height, frame)
            } else null
            val placement = when {
                current != null -> placementFields(current, draft.screen, "unchanged")
                where != null -> Obj(buildMap {
                    put("operation", Str("fits"))
                    where.cell?.let { putAll(cellFields(it)) }
                    where.frame?.let { put("frame", frameFields(it, where.metrics, where.rect)) }
                })
                else -> Obj(mapOf("operation" to Str("not_requested")))
            }
            return Answer.Ok(Obj(buildMap {
                put("operation", Str("checked"))
                put("draftId", Str(token))
                put("screen", Str(draft.screen.key))
                put("page", number(where?.page ?: draft.session.page))
                draft.session.face?.let { put("face", Str(it)) }
                put("title", Str(design.title))
                put("presetFormat", number(design.format))
                put("layerCount", number(design.layers))
                put("declaredActionCount", number(design.actions))
                put("declaredFlowCount", number(design.flows))
                put("placement", placement)
                put("kustomImportVerified", bool(false))
            }))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Answer.Error(e.message ?: "could not validate the KWGT draft")
        } finally {
            running = null
        }
    }

    private fun packDraft(draft: Draft, preset: ByteArray?, output: OutputStream, revision: String): KwgtDraft.Design {
        if (preset != null) return KwgtDraft.packNative(draft.target?.archive, preset, output, revision)
        val relative = runtime.proot.home.relativeTo(runtime.proot.filesDir).toPath().resolve("${KwgtDraft.GUEST_DIR}/drafts/${draft.session.token}")
        return KwgtDraft.pack(runtime.proot.filesDir, relative, output, revision)
    }

    private object DiscardOutput : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    private suspend fun pack(draft: Draft, archive: File, preset: ByteArray?): String = withContext(Dispatchers.IO) {
        val tmp = File(archive.parentFile, ".${archive.name}.tmp")
        try {
            tmp.parentFile?.mkdirs()
            val title = tmp.outputStream().use { output -> packDraft(draft, preset, output, archive.name).title }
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

    private suspend fun askToBind(id: Int, info: AppWidgetProviderInfo, remote: Boolean): Boolean {
        val intent = catalog.bindIntent(id, info) ?: return false
        val token = UUID.randomUUID().toString()
        val result = CompletableDeferred<Boolean>()
        val consent = Consent(token, intent, result)
        pendingConsent = consent
        try {
            KwgtBindActivity.open(context, token, remote)
            return withTimeoutOrNull(70_000L) { result.await() } == true
        } finally {
            pendingConsent = null
            if (!result.isCompleted) consent.screen?.get()?.expire()
            if (remote) KwgtBindActivity.dismissNotification(context, token)
        }
    }

    private fun bound(id: Int) = catalog.info(id)?.let { it.provider == PROVIDER && it.profile == Process.myUserHandle() } == true

    private fun facePage(screen: Screen, face: String): Int? = widgets.itemsByPageOn(screen).entries.singleOrNull { (_, items) ->
        layout.owner(items, screen)?.key == face
    }?.key

    private fun newGridPage(pages: Map<Int, List<HomeItem>>) = (pages.keys.filter { it > 0 }.maxOrNull() ?: 0) + 1

    private fun spot(draft: Draft, width: Int, height: Int, origin: Pair<Int, Int>?, exceptId: Int? = null, frame: FaceFrame? = null): Spot? {
        if (!widgets.home.acceptsPlacements || draft.nativeDesign && !draftPageAvailable(draft)) return null
        val face = draft.session.face
        val pages = widgets.itemsByPageOn(draft.screen)
        val page = when {
            face != null -> facePage(draft.screen, face) ?: return null
            draft.newGrid && draft.target == null -> newGridPage(pages)
            else -> draft.session.page
        }
        val metrics = layout.measured(face != null)?.takeIf { it.screen == draft.screen }
            ?.let { if (face == null) it else it.withUsedRows(layout.usedRows(pages.values.flatten(), draft.screen)) }
            ?: if (frame == null) draft.metrics else return null
        val cols = metrics.columns.takeIf { it == layout.columnsOf(draft.screen) } ?: return null
        val rows = metrics.rows
        if (frame == null && (width !in 1..cols || height !in 1..rows)) return null
        if (frame != null && (face == null || layout.screen != draft.screen)) return null
        val current = pages[page].orEmpty()
        val onPage = current.filterNot { it is AndroidWidget && it.id == exceptId }
        if (face == null && (isFacePage(page) || onPage.any(HomeItem::isFace))) return null
        val layerItems = if (face == null) onPage else onPage.filter(HomeItem::isFaceLayer)
        val viewport = metrics.viewport
        val floating = if (face == null) emptyList() else layout.faceFrameObstacles(current, metrics, exceptId?.let { AndroidWidget.keyOf(it) })
        fun clear(c: Cell) = metrics.gridRect(c)?.let { r -> floating.none(r::intersectsFrame) } ?: true
        val occupied = layerItems.mapNotNull { item ->
            val cell = layout.cell(item.key, draft.screen) ?: return@mapNotNull null
            val sized = if (item.resizable) cell else cell.copy(w = 1, h = 1)
            if (face == null) sized else metrics.fitCell(sized)
        }.toMutableList()
        for (item in layerItems.filter { layout.cell(it.key, draft.screen) == null && layout.faceFrame(it.key, draft.screen) == null }) {
            val (w, h) = item.size ?: (cols / 2 to 3)
            kwgtFreeCell(cols, rows, w.coerceIn(1, cols), h.coerceIn(1, rows), occupied, fits = ::clear)?.let(occupied::add)
        }
        val rect = frame?.let {
            val bounds = it.resolve(viewport ?: return null) ?: return null
            if (floating.any(bounds::intersectsFrame) || occupied.mapNotNull(metrics::gridRect).any(bounds::intersectsFrame)) return null
            bounds
        }
        val cell = if (frame == null) kwgtFreeCell(cols, rows, width, height, occupied, origin, ::clear) ?: return null else null
        val main = when {
            draft.screen == Screen.MAIN -> page
            face != null -> facePage(Screen.MAIN, face) ?: return null
            draft.remote -> newGridPage(widgets.itemsByPageOn(Screen.MAIN))
            else -> 1
        }
        return Spot(page, metrics, cell, main, frame, rect)
    }

    private fun noRoom(draft: Draft, width: Int, height: Int, frame: FaceFrame?) = if (frame == null) {
        Answer.Error("the requested ${width}x$height rectangle does not fit on ${draft.session.face ?: "page ${draft.session.page}"}; check the grid and choose an open position")
    } else {
        Answer.Error("the free frame does not fit or overlaps another KWGT widget; check the current screen and viewportDp with kwgt pages")
    }

    private fun updateSize(id: Int, spot: Spot) {
        val (w, h) = if (spot.rect != null) {
            val density = requireNotNull(spot.metrics.viewport).density
            (spot.rect.width / density).roundToInt().coerceAtLeast(1) to (spot.rect.height / density).roundToInt().coerceAtLeast(1)
        } else {
            val (cellW, cellH, gap) = spot.metrics.geometry
            val density = context.resources.displayMetrics.density
            val dimensions = GridDimensions(cellW / density, cellH / density, gap / density, spot.metrics.turned)
            val cell = requireNotNull(spot.cell)
            dimensions.dp(cell.w, cell.h)
        }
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

    private suspend fun status(id: Int, authority: String = AUTHORITY): KwgtWidgetState? = statusQuery.read { signal ->
        val uri = Uri.parse("content://$authority/kwgt/$id/info")
        signal.throwIfCanceled()
        context.contentResolver.query(uri, null, null, null, null, signal)?.use { cursor ->
            signal.throwIfCanceled()
            if (!cursor.moveToFirst()) return@use null
            signal.throwIfCanceled()
            val configured = cursor.getInt(cursor.getColumnIndexOrThrow("configured")) == 1
            signal.throwIfCanceled()
            KwgtWidgetState(configured, cursor.getString(cursor.getColumnIndexOrThrow("title")))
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

    private fun number(value: Int) = Num(value.toDouble())

    private fun cellFields(cell: Cell) = mapOf("x" to number(cell.x), "y" to number(cell.y), "columns" to number(cell.w), "rows" to number(cell.h))

    private fun viewportFields(v: FaceViewport) = Obj(mapOf(
        "width" to Num(v.width.toDouble() / v.density),
        "height" to Num(v.height.toDouble() / v.density),
    ))

    private fun frameFields(frame: FaceFrame, metrics: HomeGridMetrics?, drawn: androidx.compose.ui.unit.IntRect?) = Obj(buildMap {
        listOf("width", "height", "left", "top").zip(frame.words).forEach { (key, text) -> put(key, Str(text)) }
        val v = metrics?.viewport
        if (v != null && drawn != null) {
            put("boundsDp", Obj(mapOf("x" to Num((drawn.left - v.left).toDouble() / v.density), "y" to Num((drawn.top - v.top).toDouble() / v.density),
                "width" to Num(drawn.width.toDouble() / v.density), "height" to Num(drawn.height.toDouble() / v.density))))
        }
    })

    private fun success(widget: AndroidWidget, screen: Screen, operation: String) = Answer.Ok(placementFields(widget, screen, operation))

    private fun placementFields(widget: AndroidWidget, screen: Screen, operation: String) = Obj(buildMap {
        put("id", number(widget.id))
        put("title", Str(widget.label))
        put("page", number(widget.page))
        put("screen", Str(screen.key))
        val pages = widgets.itemsByPageOn(screen)
        val items = pages[widget.page].orEmpty()
        val face = layout.owner(items, screen)?.key
        if (face != null) put("face", Str(face))
        val metrics = layout.measured(face != null)?.takeIf { it.screen == screen }
            ?.let { if (face == null) it else it.withUsedRows(layout.usedRows(pages.values.flatten(), screen)) }
        val frame = layout.faceFrame(widget.key, screen)
        if (frame != null) {
            val drawn = if (face != null && metrics != null) layout.displayedFaceFrames(items, metrics).firstOrNull { it.first.key == widget.key }?.second else null
            put("frame", frameFields(frame, metrics, drawn))
        } else {
            put("columns", number(widget.size.first))
            put("rows", number(widget.size.second))
            layout.cell(widget.key, screen)?.let { putAll(cellFields(it)) }
        }
        metrics?.let { put("turned", bool(it.turned)) }
        put("operation", Str(operation))
    })

    companion object {
        const val PACKAGE = "org.kustom.widget"
        private const val AUTHORITY = "$PACKAGE.content"
        private const val TAG = "KWGT"
        private const val EDIT_SEED = "omalauncher-kwgt-edit-"
        private const val KWGT_USAGE = "omalauncher kwgt capabilities | pages | inspect <id> | preview <id> | capture <id|current|page:<number>|face.owl> [--series] [--label <name>] | probe <id> | begin [page|face.owl|new-grid] | edit <id> | apply/check <draft-id> [<columns> <rows> [<x> <y>]] | layout <draft-id> <columns> <rows> <x> <y> | apply-free/check-free/layout-free <draft-id> <width> <height> <left> <top> | apps <draft-id> <name>"
        private val FIRE = ComponentName(PACKAGE, "org.kustom.lib.tasker.FireReceiver")
        private val PROVIDER = ComponentName(PACKAGE, "$PACKAGE.providers.WidgetProvider1x1")
    }
}

internal data class KwgtPlacementIdentity(val id: Int, val screen: Screen, val page: Int, val face: String?, val label: String) {
    fun report(bound: Boolean, state: KwgtWidgetState?, archives: List<File>): Obj {
        val reported = state?.title?.takeIf { bound && state.configured && it.isNotBlank() }
        val archive = if (reported != null) activeKwgtArchive(archives, id, state) else null
        val confirmed = if (archive != null && reported != null) KwgtDraft.displayTitle(reported, archive.name) else null
        val archivedDesign = archive?.let { runCatching { KwgtDraft.archiveDesign(it) }.getOrNull() }
        val status = when {
            !bound -> "unbound"
            state == null -> "provider_unavailable"
            !state.configured -> "not_configured"
            reported == null -> "title_unavailable"
            confirmed == null -> "provider_only"
            else -> "confirmed_archive"
        }
        return Obj(mapOf(
            "id" to Num(id.toDouble()), "screen" to Str(screen.key), "page" to Num(page.toDouble()), "face" to (face?.let(::Str) ?: Null),
            "launcherLabel" to Str(label), "kwgtReportedTitle" to (reported?.let(::Str) ?: Null),
            "confirmedPresetTitle" to (confirmed?.let(::Str) ?: Null), "labelMismatch" to (confirmed?.let { bool(label != it) } ?: Null),
            "archivedPresetFormat" to (archivedDesign?.let { Num(it.format.toDouble()) } ?: Null),
            "archivedFlowCount" to (archivedDesign?.let { Num(it.flows.toDouble()) } ?: Null),
            "titleStatus" to Str(status), "liveDesignInspected" to bool(false),
        ))
    }
}
