package dev.omalauncher.ui.home

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import dev.omalauncher.Runtime
import dev.omalauncher.system.registerNotExported
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.Alarm
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

internal data class NowEvent(val id: String, val startMs: Long, val endMs: Long, val allDay: Boolean, val title: String?)

private const val DAY_MS = 86_400_000L

private fun <T> Flow<T>.nowValues(empty: T): Flow<T> = catch {
    if (it is CancellationException || it !is Exception) throw it
    emit(empty)
}.distinctUntilChanged()

private fun Value?.milliseconds(): Long? {
    val ms = (this as? Num)?.v?.times(1_000.0) ?: return null
    return if (ms >= 0.0 && ms < Long.MAX_VALUE.toDouble()) ms.roundToLong() else null
}

private fun calendarEvent(value: Value, privateTitles: Boolean): NowEvent? {
    val fields = (value as? Obj)?.fields ?: return null
    val id = (fields["id"] as? Str)?.v ?: return null
    val event = id.substringBefore('-').toLongOrNull() ?: return null
    val begin = id.substringAfter('-', "").toLongOrNull() ?: return null
    if (event < 0 || begin < 0) return null
    val start = fields["start"].milliseconds() ?: return null
    val end = fields["end"].milliseconds() ?: return null
    if (end <= start) return null
    val allDay = (fields["allDay"] as? Bool)?.v ?: return null
    val title = if (privateTitles) null else (fields["title"] as? Str)?.v?.trim()?.takeIf { it.isNotEmpty() }
    return NowEvent(id, start, end, allDay, title)
}

internal fun Flow<Value>.nowEventUpdates(privateTitles: Boolean): Flow<List<NowEvent>> = map { value ->
    val fields = (value as? Obj)?.fields
    if ((fields?.get("granted") as? Bool)?.v != true) emptyList()
    else (fields["events"] as? Lst)?.items.orEmpty().mapNotNull { calendarEvent(it, privateTitles) }
}.nowValues(emptyList())

internal fun nowEvents(runtime: Runtime, privateTitles: Boolean): Flow<List<NowEvent>> =
    runtime.calendar.summaryUpdates(privateTitles).nowEventUpdates(privateTitles)

internal fun nextNowEvent(events: List<NowEvent>, nowMs: Long): NowEvent? {
    if (nowMs < 0) return null
    return events.asSequence().filter {
        it.startMs >= 0 && it.endMs > it.startMs && it.endMs > nowMs && it.startMs - nowMs < DAY_MS
    }.minWithOrNull(compareBy({ it.allDay }, { maxOf(nowMs, it.startMs) }, { it.endMs }, { it.id }))
}

internal fun nowAlarmTime(value: Value, nowMs: Long): Long? {
    val fields = (value as? Obj)?.fields ?: return null
    if ((fields["set"] as? Bool)?.v != true) return null
    return fields["time"].milliseconds()?.takeIf { it > nowMs }
}

internal fun nowAlarm(context: Context): Flow<Long?> =
    flow { emitAll(Alarm(context).updates()) }
        .map { nowAlarmTime(it, System.currentTimeMillis()) }
        .nowValues(null)

internal fun nowBatteryLevel(level: Int, scale: Int): Int? {
    val maximum = if (scale > 0) scale else 100
    return if (level in 0..maximum) (level * 100L / maximum).toInt() else null
}

internal fun nowBattery(context: Context): Flow<Int?> =
    callbackFlow<Intent> {
        val receiver = context.registerNotExported(IntentFilter(Intent.ACTION_BATTERY_CHANGED)) { trySend(it) }
        awaitClose { context.unregisterReceiver(receiver) }
    }.conflate().map { intent ->
        if (!intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) null else nowBatteryLevel(
            intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100),
        )
    }.nowValues(null)
