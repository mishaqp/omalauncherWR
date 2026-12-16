package dev.omalauncher.ui.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.BitmapFactory
import android.os.Process
import android.os.UserHandle
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.androidwindow.AndroidWindows
import dev.omalauncher.androidwindow.RecentWindow
import dev.omalauncher.apps.AndroidApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val labelControls = Regex("[\\p{Cc}\u2028-\u202E\u2066-\u2069]")

internal data class AndroidChoice(val app: AndroidApp, val recent: RecentWindow? = null)

private fun AndroidApp.cleanLabel() = copy(
    label = labelControls.replace(label.take(128), " ").trim().ifEmpty { component.packageName },
)

private fun Context.windowApps(catalog: List<AndroidApp>): List<AndroidChoice> {
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val activities = try {
        packageManager.queryIntentActivities(main, 0)
    } catch (_: RuntimeException) {
        return emptyList()
    }
    val self = Process.myUserHandle()
    val allowed = activities.mapNotNullTo(HashSet()) {
        val info = it.activityInfo ?: return@mapNotNullTo null
        val app = info.applicationInfo
        if (!info.exported || !info.enabled || !info.permission.isNullOrEmpty() || info.packageName == packageName ||
            !app.enabled || app.flags and ApplicationInfo.FLAG_SUSPENDED != 0 ||
            !Process.isApplicationUid(app.uid) || UserHandle.getUserHandleForUid(app.uid) != self
        ) return@mapNotNullTo null
        ComponentName(info.packageName, info.name)
    }
    return catalog.mapNotNull { app ->
        if (app.profile != null || app.user != self || app.component !in allowed) return@mapNotNull null
        AndroidChoice(app.cleanLabel())
    }
}

private fun Context.runningApps(catalog: List<AndroidApp>, tasks: List<RecentWindow>): List<AndroidChoice> {
    val self = Process.myUserHandle()
    val names = tasks.mapTo(HashSet()) { it.component.packageName }
    val packages = catalog.filter { it.profile == null && it.user == self && it.component.packageName in names }
        .groupBy { it.component.packageName }
    return tasks.distinctBy { it.taskId }.mapNotNull { task ->
        val pkg = task.component.packageName
        if (task.taskId <= 0 || pkg == packageName || !Process.isApplicationUid(task.uid) ||
            UserHandle.getUserHandleForUid(task.uid) != self
        ) return@mapNotNull null
        val apps = packages[pkg].orEmpty()
        val app = apps.firstOrNull { it.component == task.component } ?: apps.firstOrNull() ?: AndroidApp(pkg, task.component, self)
        AndroidChoice(app.cleanLabel(), task)
    }
}

@Composable
private fun TaskPreview(windows: AndroidWindows, entry: RecentWindow) {
    val preview by produceState<ImageBitmap?>(null, windows, entry) {
        val data = windows.thumbnail(entry) ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth in 1..512 && bounds.outHeight in 1..512) {
                BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
            } else null
        }
    }
    Box(Modifier.size(58.dp, 70.dp), contentAlignment = Alignment.Center) {
        preview?.let { bitmap ->
            val shape = RoundedCornerShape(4.dp)
            Image(bitmap, null, Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height)
                .clip(shape).border(1.dp, LocalWindowInk.current.line, shape).testTag("window_recent_preview_${entry.taskId}"))
        }
    }
}

@Composable
internal fun AndroidPicker(
    runtime: Runtime,
    recent: Boolean,
    query: String,
    edit: (String) -> Unit,
    selected: Set<String> = emptySet(),
    select: (AndroidChoice) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val catalog = runtime.androidApps
    val source = catalog.apps.toList()
    val windows = runtime.androidWindows
    val tag = if (recent) "window_recent" else "window_android"
    val choices = if (recent) {
        val tasks = windows.recents
        remember(source, tasks) { tasks?.let { context.runningApps(source, it) } }
    } else {
        produceState<List<AndroidChoice>?>(null, source, catalog.listed) {
            value = if (catalog.listed) withContext(Dispatchers.IO) { context.windowApps(source) } else null
        }.value
    }
    val matches = remember(choices, query) {
        val text = query.trim()
        choices.orEmpty().filter {
            it.app.label.contains(text, ignoreCase = true) || it.app.component.packageName.contains(text, ignoreCase = true) ||
                it.recent?.let { task -> "#${task.taskId}".contains(text) } == true
        }
    }
    val duplicates = remember(choices) {
        choices.orEmpty().groupingBy { it.app.component.packageName }.eachCount().filterValues { it > 1 }.keys
    }
    val focus = LocalFocusManager.current
    val ink = LocalWindowInk.current
    val style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp)
    val hint = stringResource(R.string.hypr_android_search)
    Row(
        Modifier.fillMaxWidth().border(1.dp, ink.line, RoundedCornerShape(7.dp)).height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            query, { edit(it.take(128)) },
            Modifier.weight(1f).heightIn(min = 44.dp).testTag("${tag}_search")
                .semantics { contentDescription = hint }.padding(horizontal = 10.dp, vertical = 11.dp),
            singleLine = true, textStyle = style, cursorBrush = SolidColor(ink.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) BasicText(hint, style = style.copy(color = ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            WindowTool(WindowIcon.Close, stringResource(R.string.home_clear_text), "${tag}_clear") { edit("") }
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("${tag}_list"), state = list) {
        if (matches.isEmpty()) item {
            val error = if (recent) windows.recentError else null
            val label = when {
                error != null -> stringResource(R.string.hypr_android_failed) + " · " + error
                choices == null -> stringResource(R.string.pages_loading)
                recent && query.isBlank() -> stringResource(R.string.hypr_tasks_empty)
                else -> stringResource(R.string.hypr_android_empty)
            }
            BasicText(label, Modifier.testTag("${tag}_empty").padding(12.dp), style = style.copy(color = ink.muted))
        }
        itemsIndexed(matches, key = { _, row -> row.recent?.taskId ?: row.app.key }) { index, choice ->
            val app = choice.app
            val task = choice.recent
            Row(
                Modifier.fillMaxWidth().testTag("${tag}_choose_$index").clickable(role = Role.Button) {
                    focus.clearFocus()
                    select(choice)
                }.heightIn(min = 54.dp).padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = catalog.icons[app.key]
                if (icon != null) Image(icon, null, Modifier.size(32.dp))
                else WindowGlyph(WindowIcon.Phone, ink.muted, Modifier.size(32.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BasicText(app.label, Modifier.weight(1f, fill = false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (task != null) BasicText("#${task.taskId}", style = style.copy(fontSize = 12.sp, color = ink.accent))
                    }
                    val pkg = app.component.packageName
                    BasicText(
                        if (task == null && pkg in duplicates) app.component.flattenToShortString() else pkg,
                        style = style.copy(fontSize = 11.sp, color = ink.muted, textDirection = TextDirection.Ltr),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (app.component.flattenToString() in selected) WindowGlyph(WindowIcon.Check, ink.accent)
                if (task != null) TaskPreview(windows, task)
            }
        }
    }
}
