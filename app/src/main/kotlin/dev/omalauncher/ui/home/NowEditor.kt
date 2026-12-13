package dev.omalauncher.ui.home

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelSearchField
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.rememberAskPermission
import dev.omalauncher.ui.settings.SwitchRow
import java.io.IOException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private class NowDraft(val base: NowOptions) {
    var options by mutableStateOf(base)
    val changed get() = options != base
    var choosingCity by mutableStateOf(false)
    var discard by mutableStateOf(false)
    var conflict by mutableStateOf(false)
    var failed by mutableStateOf(false)

    fun edit(next: NowOptions) {
        options = next
        failed = false
    }
}

@Composable
internal fun NowEditor(runtime: Runtime, state: LauncherState) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var draft by remember(runtime) { mutableStateOf<NowDraft?>(null) }
    var busy by remember(runtime) { mutableStateOf(true) }
    suspend fun load() {
        val before = runtime.nowOptions
        try {
            val saved = runtime.now.load()
            if (runtime.nowOptions === before) runtime.nowOptions = saved
            draft = NowDraft(saved)
        } catch (_: IOException) {
            draft?.failed = true
        } finally {
            busy = false
        }
    }
    LaunchedEffect(runtime) { load() }
    fun reload() {
        if (busy) return
        busy = true
        scope.launch { load() }
    }
    fun close() {
        state.editingNow = false
    }
    val current = draft
    fun back() {
        when {
            busy -> Unit
            current == null -> close()
            current.choosingCity -> current.choosingCity = false
            current.changed -> current.discard = true
            else -> close()
        }
    }
    BackHandler { back() }
    val title = stringResource(R.string.now_title)
    if (busy || current == null) {
        OverlayPanel(title, ::back, contentWidth = ReadingWidth, onBack = null) {
            if (busy) {
                BasicText(stringResource(R.string.pages_loading), style = Mono.copy(color = Palette.muted))
            } else {
                BasicText(stringResource(R.string.now_failed), style = Mono.copy(color = Palette.red))
                BracketAction(stringResource(R.string.home_retry), Palette.accent, onClick = ::reload)
            }
        }
        return
    }
    if (current.choosingCity) {
        NowCityPicker(runtime, ::back) { city ->
            current.edit(current.options.copy(weather = true, city = city))
            current.choosingCity = false
        }
        return
    }
    fun save() {
        val next = current.options
        if (busy || !current.changed || !next.valid) return
        busy = true
        scope.launch {
            try {
                runtime.nowOptions = runtime.now.save(current.base, next)
                close()
            } catch (_: NowConflict) {
                current.conflict = true
            } catch (_: IOException) {
                current.failed = true
            } finally {
                busy = false
            }
        }
    }
    OverlayPanel(
        if (current.changed) stringResource(R.string.editor_title_unsaved, title) else title, ::back,
        actions = {
            if (current.changed && current.options.valid) BracketAction(stringResource(R.string.editor_save), Palette.accent, onClick = ::save)
        },
        contentWidth = ReadingWidth, onBack = null, scrollsUnderBars = true,
    ) {
        if (current.failed || !current.options.valid) {
            BasicText(
                stringResource(if (current.failed) R.string.now_failed else R.string.now_required),
                Modifier.padding(vertical = 6.dp), style = Mono.copy(color = Palette.red),
            )
        }
        NowSettings(runtime, current, list)
    }
    if (current.discard) ConfirmDialog(
        stringResource(R.string.studio_discard), stringResource(R.string.editor_save_confirm_message),
        stringResource(R.string.studio_discard_action), { current.discard = false }, onConfirm = ::close,
    )
    if (current.conflict) ConfirmDialog(
        title, stringResource(R.string.dock_conflict), stringResource(R.string.dock_reload), { current.conflict = false },
    ) {
        current.conflict = false
        reload()
    }
}

@Composable
private fun NowSwitch(label: Int, on: Boolean, change: (Boolean) -> Unit) {
    SwitchRow(
        stringResource(label), stringResource(if (on) R.string.style_on else R.string.style_off), on,
        { change(true) }, { change(false) },
    )
}

@Composable
private fun NowSettings(runtime: Runtime, draft: NowDraft, list: LazyListState) {
    val context = LocalContext.current
    val permission = Manifest.permission.READ_CALENDAR
    val declared = remember(context) { context.declares(permission) }
    var granted by remember(context) { mutableStateOf(declared && context.hasPermission(permission)) }
    fun recheck() {
        granted = declared && context.hasPermission(permission)
        runtime.calendar.recheck()
    }
    LifecycleResumeEffect(runtime) {
        recheck()
        onPauseOrDispose {}
    }
    val ask = rememberAskPermission(permission) {
        recheck()
        if (granted) draft.edit(draft.options.copy(calendar = true))
    }
    val options = draft.options
    LazyColumn(
        Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = LocalPanelScrollEnd.current,
    ) {
        item {
            SwitchRow(
                stringResource(R.string.now_home), stringResource(R.string.now_hint), options.home,
                { draft.edit(options.copy(home = true)) }, { draft.edit(options.copy(home = false)) },
            )
        }
        item { NowSwitch(R.string.now_source_date, options.date) { draft.edit(options.copy(date = it)) } }
        item { NowSwitch(R.string.now_battery, options.battery) { draft.edit(options.copy(battery = it)) } }
        item { NowSwitch(R.string.now_alarm, options.alarm) { draft.edit(options.copy(alarm = it)) } }
        if (granted || options.calendar) item {
            NowSwitch(R.string.now_calendar, options.calendar) { draft.edit(options.copy(calendar = it)) }
        }
        if (declared && !granted) item {
            Column(Modifier.card()) {
                if (!options.calendar) BasicText(stringResource(R.string.now_calendar), style = Mono)
                BracketAction(stringResource(R.string.now_permission), Palette.accent, onClick = ask)
            }
        }
        if (options.calendar) item {
            NowSwitch(R.string.now_private, options.privateTitles) { draft.edit(options.copy(privateTitles = it)) }
        }
        item {
            SwitchRow(
                stringResource(R.string.now_weather), options.city?.name ?: stringResource(R.string.now_weather_info), options.weather,
                { if (options.city == null) draft.choosingCity = true else draft.edit(options.copy(weather = true)) },
                { draft.edit(options.copy(weather = false)) },
            )
        }
        if (options.city != null) item {
            Column(Modifier.card()) {
                BasicText(stringResource(R.string.now_weather_info), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                BracketAction(stringResource(R.string.now_find), Palette.accent) { draft.choosingCity = true }
                BracketAction(stringResource(R.string.home_remove), Palette.red) { draft.edit(options.copy(weather = false, city = null)) }
            }
        }
    }
}

@Composable
private fun NowCityPicker(runtime: Runtime, back: () -> Unit, pick: (NowCity) -> Unit) {
    var query by remember { mutableStateOf("") }
    var request by remember { mutableStateOf<String?>(null) }
    var cities by remember { mutableStateOf<List<NowCity>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val language = LocalConfiguration.current.locales[0].language
    val keyboard = LocalSoftwareKeyboardController.current
    val canSearch = query.trim().length in 2..80 && request == null
    LifecycleResumeEffect(runtime) {
        onPauseOrDispose { request = null }
    }
    fun find() {
        if (!canSearch) return
        keyboard?.hide()
        failed = false
        cities = null
        request = query.trim()
    }
    LaunchedEffect(request) {
        val name = request ?: return@LaunchedEffect
        try {
            val results = runtime.nowWeather.search(name, language)
            if (isActive && request == name) cities = results
        } catch (_: IOException) {
            if (isActive && request == name) failed = true
        } finally {
            if (isActive && request == name) request = null
        }
    }
    OverlayPanel(
        stringResource(R.string.now_city), back, contentWidth = ReadingWidth, onBack = back, scrollsUnderBars = true,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = LocalPanelScrollEnd.current,
        ) {
            item {
                BasicText(stringResource(R.string.now_weather_info), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
            item {
                Column(Modifier.card()) {
                    PanelSearchField(query, {
                        if (it != query && it.length <= 80 && it.none(Char::isISOControl)) {
                            request = null
                            cities = null
                            failed = false
                            query = it
                        }
                    }, stringResource(R.string.now_city), onSearch = ::find, autoCorrect = false)
                    if (canSearch) BracketAction(stringResource(R.string.now_find), Palette.accent, onClick = ::find)
                }
            }
            if (request != null) item { BasicText(stringResource(R.string.pages_loading), style = Mono.copy(color = Palette.muted)) }
            if (failed) item { BasicText(stringResource(R.string.now_unavailable), style = Mono.copy(color = Palette.red)) }
            if (cities?.isEmpty() == true) item { BasicText(stringResource(R.string.now_no_city), style = Mono.copy(color = Palette.muted)) }
            items(cities.orEmpty()) { city ->
                BasicText(city.name, Modifier.card { pick(city) }, style = Mono.copy(fontSize = TextSize.Item))
            }
        }
    }
}
