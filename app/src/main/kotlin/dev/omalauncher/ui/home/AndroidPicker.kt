package dev.omalauncher.ui.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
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
import androidx.compose.ui.graphics.SolidColor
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
import dev.omalauncher.apps.AndroidApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val labelControls = Regex("[\\p{Cc}\u2028-\u202E\u2066-\u2069]")

private fun Context.windowApps(catalog: List<AndroidApp>): List<AndroidApp> {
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
        val label = labelControls.replace(app.label.take(128), " ").trim().ifEmpty { app.component.packageName }
        app.copy(label = label)
    }
}

@Composable
internal fun AndroidPicker(runtime: Runtime, select: (AndroidApp) -> Unit) {
    val context = LocalContext.current.applicationContext
    val catalog = runtime.androidApps
    val source = catalog.apps.toList()
    val choices by produceState<List<AndroidApp>?>(null, source, catalog.listed) {
        value = if (catalog.listed) withContext(Dispatchers.IO) { context.windowApps(source) } else null
    }
    var query by remember { mutableStateOf("") }
    val matches = remember(choices, query) {
        val text = query.trim()
        choices.orEmpty().filter {
            it.label.contains(text, ignoreCase = true) || it.component.packageName.contains(text, ignoreCase = true)
        }
    }
    val duplicates = remember(choices) {
        choices.orEmpty().groupingBy { it.component.packageName }.eachCount().filterValues { it > 1 }.keys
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
            query, { query = it.take(128) },
            Modifier.weight(1f).heightIn(min = 44.dp).testTag("window_android_search")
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
            WindowTool(WindowIcon.Close, stringResource(R.string.home_clear_text), "window_android_clear") { query = "" }
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("window_android_list"), state = list) {
        if (matches.isEmpty()) item {
            val label = if (choices == null) R.string.pages_loading else R.string.hypr_android_empty
            BasicText(stringResource(label), Modifier.testTag("window_android_empty").padding(12.dp), style = style.copy(color = ink.muted))
        }
        itemsIndexed(matches, key = { _, app -> app.key }) { index, app ->
            Row(
                Modifier.fillMaxWidth().testTag("window_android_choose_$index").clickable(role = Role.Button) {
                    focus.clearFocus()
                    select(app)
                }.heightIn(min = 54.dp).padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = catalog.icons[app.key]
                if (icon != null) Image(icon, null, Modifier.size(32.dp))
                else WindowGlyph(WindowIcon.Phone, ink.muted, Modifier.size(32.dp))
                Column(Modifier.weight(1f)) {
                    BasicText(app.label, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val pkg = app.component.packageName
                    BasicText(
                        if (pkg in duplicates) app.component.flattenToShortString() else pkg,
                        style = style.copy(fontSize = 11.sp, color = ink.muted, textDirection = TextDirection.Ltr),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
