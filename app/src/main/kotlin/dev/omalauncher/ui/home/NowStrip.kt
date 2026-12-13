package dev.omalauncher.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.SystemPanels
import java.io.IOException
import java.text.NumberFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun NowStrip(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
    target: StudioTarget? = null,
    preview: Boolean = false,
) {
    val options = runtime.nowOptions
    val focused = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val onPage by remember(runtime, state, target, preview) {
        derivedStateOf {
            val engine = runtime.widgets
            val selected = when {
                target == null -> !state.faceShowing
                preview -> state.studio?.target == target
                else -> engine.layout.screen == target.screen && engine.layout.owner(engine.itemsOn(engine.activePage))?.key == target.file
            }
            selected && !runtime.terminals.locked && !runtime.terminals.typing && engine.openScreen == null &&
                (if (target == null) state.drawer.value < .5f else state.drawer.value <= .01f) &&
                state.pulled == null && !state.homeCovered && !state.homeMenuOpen &&
                !state.backingUp && !state.editingNow && !state.editingDock && state.dockFolder == null && state.editing == null &&
                (preview || state.studio == null)
        }
    }
    val visible = onPage && focused && lifecycle == Lifecycle.State.RESUMED
    Box(modifier.fillMaxWidth().height(STUDIO_NOW.dp).padding(horizontal = EdgeGap), contentAlignment = Alignment.Center) {
        if (visible) key(options) {
            Row(
                Modifier.fillMaxWidth().frame(1.dp, Palette.border, Palette.surface, 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    when {
                        options == null -> NowChip(
                            NowGlyph.Date, stringResource(R.string.now_setup), stringResource(R.string.now_title), preview,
                        ) { state.editingNow = true }
                        preview -> NowPreview(options)
                        else -> NowReadings(runtime, options) { state.editingNow = true }
                    }
                }
                Image(
                    Icons.Gear, stringResource(R.string.now_setup),
                    Modifier.size(48.dp).then(if (preview) Modifier else Modifier.clickable(role = Role.Button) { state.editingNow = true })
                        .padding(14.dp),
                    colorFilter = ColorFilter.tint(Palette.muted),
                )
            }
        }
    }
}

@Composable
private fun NowPreview(options: NowOptions) {
    @Composable fun Sample(icon: NowGlyph, label: Int) {
        val text = stringResource(label)
        NowChip(icon, text, text, true) {}
    }
    if (options.calendar) Sample(NowGlyph.Event, R.string.now_event)
    if (options.date) Sample(NowGlyph.Date, R.string.now_source_date)
    if (options.weather) Sample(NowGlyph.Weather, R.string.now_weather)
    if (options.alarm) Sample(NowGlyph.Alarm, R.string.now_alarm)
    if (options.battery) Sample(NowGlyph.Battery, R.string.now_battery)
}

@Composable
private fun NowReadings(runtime: Runtime, options: NowOptions, setup: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val time by produceState(System.currentTimeMillis()) {
        while (isActive) {
            val instant = System.currentTimeMillis()
            value = instant
            delay(60_000L - instant % 60_000L)
        }
    }
    val allowed = options.calendar && remember(context) { context.hasPermission(Manifest.permission.READ_CALENDAR) }
    val events = if (allowed) {
        LaunchedEffect(runtime) { runtime.calendar.recheck() }
        remember(runtime, options.privateTitles) { nowEvents(runtime, options.privateTitles) }.collectAsState(emptyList()).value
    } else emptyList()
    val event = nextNowEvent(events, time)
    val alarm = if (options.alarm) remember(context) { nowAlarm(context) }.collectAsState(null).value?.takeIf { it > time } else null
    if (event != null) {
        val label = event.title?.takeUnless { options.privateTitles } ?: stringResource(R.string.now_event)
        val whenText = if (event.allDay) context.todayText(maxOf(event.startMs, time)) else context.clockText(event.startMs)
        NowChip(NowGlyph.Event, stringResource(R.string.now_calendar), whenText + "  " + label, false) {
            runtime.calendar.open(Str(event.id))
        }
    }
    if (options.date) {
        NowChip(NowGlyph.Date, stringResource(R.string.now_source_date), context.todayText(time), false) { runtime.calendar.open(null) }
    }
    if (options.weather && options.city != null) {
        val weather by produceState<NowWeather?>(null, options.city) {
            while (isActive) {
                value = try {
                    runtime.nowWeather.current(options.city)
                } catch (_: IOException) {
                    null
                }
                delay(runtime.nowWeather.refreshDelay(options.city).coerceAtLeast(1_000L))
            }
        }
        val text = weather?.let { NumberFormat.getIntegerInstance(locale).format(it.celsius) + "°" } ?: "—"
        NowChip(nowWeatherGlyph(weather?.code), stringResource(R.string.now_forecast) + " · " + options.city.name, text, false, setup)
    }
    if (alarm != null) {
        NowChip(NowGlyph.Alarm, stringResource(R.string.now_alarm), context.clockText(alarm), false) {
            try {
                context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: RuntimeException) {
                context.nowUnavailable()
            }
        }
    }
    if (options.battery) {
        val level by remember(context) { nowBattery(context) }.collectAsState(null)
        val text = level?.let { NumberFormat.getPercentInstance(locale).format(it / 100.0) } ?: "—"
        NowChip(NowGlyph.Battery, stringResource(R.string.now_battery), text, false) {
            if (!SystemPanels(context).tryOpen("battery")) context.nowUnavailable()
        }
    }
    if (event == null && alarm == null && !options.date && !options.battery && !options.weather) {
        val empty = if (options.calendar && !allowed) R.string.now_permission else R.string.now_empty
        NowChip(NowGlyph.Date, stringResource(R.string.now_title), stringResource(empty), false, setup)
    }
}

private fun Context.todayText(time: Long) = DateUtils.formatDateTime(
    this, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_NO_YEAR,
)

private fun Context.clockText(time: Long): String {
    val flags = if (DateUtils.isToday(time)) 0 else DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
    return DateUtils.formatDateTime(this, time, flags or DateUtils.FORMAT_SHOW_TIME)
}

private fun Context.nowUnavailable() = Toast.makeText(this, R.string.now_unavailable, Toast.LENGTH_SHORT).show()

@Composable
private fun NowChip(icon: NowGlyph, label: String, text: String, preview: Boolean, click: () -> Unit) {
    Row(
        Modifier.height(STUDIO_NOW.dp).widthIn(min = 48.dp, max = 224.dp)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .then(if (preview) Modifier else Modifier.clickable(role = Role.Button, onClick = click))
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NowIcon(icon)
        BasicText(text, style = Mono.copy(fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
