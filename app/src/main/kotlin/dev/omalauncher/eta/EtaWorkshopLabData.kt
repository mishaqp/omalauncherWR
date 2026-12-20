package dev.omalauncher.eta

import android.view.Surface
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.runtime.Motion
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.sqrt

internal fun etaWorkshopSizes(program: Program, columns: Int): List<Pair<Int, Int>> {
    if (program.kind != OwlKind.Widget) return emptyList()
    val width = columns.coerceIn(1, 12)
    val minWidth = program.minSize.first.coerceIn(1, width)
    val minHeight = program.minSize.second.coerceIn(1, 24)
    val preferred = program.size ?: (width / 2 to 3)
    return listOf(preferred, 2 to 1, 3 to 2, 4 to 2, width to 3).map { (w, h) ->
        w.coerceIn(minWidth, width) to h.coerceIn(minHeight, 24)
    }.distinct()
}

internal enum class EtaWorkshopSource(val kind: String) {
    Battery("android.battery"), Power("android.power"), Clock("clock"), Motion("android.motion"),
    Media("android.media"), Device("android.device");

    companion object {
        fun usedBy(program: Program): List<EtaWorkshopSource> {
            val kinds = program.globals.filterIsInstance<Global.Source>().map { it.kind }
            return entries.filter { it.kind in kinds }
        }
    }
}

internal data class EtaWorkshopLabData(
    val level: Int = 72,
    val charging: Boolean = false,
    val temperature: Int = 31,
    val day: LocalDate = LocalDate.now(),
    val minute: Int = 10 * 60 + 15,
    val tiltX: Int = 0,
    val tiltY: Int = 0,
    val playing: Boolean = true,
    val position: Int = 40,
    val sdk: Int = 35,
) {
    val time: LocalTime get() = LocalTime.ofSecondOfDay(minute * 60L)
    val android: String get() = when (sdk) {
        32 -> "12L"
        in 29..31 -> (sdk - 19).toString()
        else -> (sdk - 20).toString()
    }

    fun samples(sources: List<EtaWorkshopSource>, zone: ZoneId = ZoneId.systemDefault()): Map<String, Value> =
        sources.associate { source -> source.kind to when (source) {
            EtaWorkshopSource.Battery -> Obj(mapOf(
                "level" to Num(level.toDouble()), "temp" to Num(temperature.toDouble()),
                "charging" to bool(charging), "status" to Str(if (charging) "charging" else "on battery"),
                "plugged" to if (charging) Str("usb") else Null, "health" to Str("good"),
                "technology" to Str("Li-ion"), "voltage" to Num(4.0), "cycles" to Num(250.0),
            ))
            EtaWorkshopSource.Power -> {
                val current = if (charging) 1500.0 else -400.0
                Obj(mapOf(
                    "current" to Num(current), "currentAvg" to Num(current), "watts" to Num(current * 0.004),
                    "charge" to Num(level * 45.0), "chargeTime" to if (charging) Num((100 - level) * 108.0) else Null,
                    "maxCurrent" to if (charging) Num(2000.0) else Null, "maxVoltage" to if (charging) Num(5.0) else Null,
                ))
            }
            EtaWorkshopSource.Clock -> Num(day.atTime(time).atZone(zone).toEpochSecond().toDouble())
            EtaWorkshopSource.Motion -> {
                val x = tiltX / 100.0
                val y = tiltY / 100.0
                Motion.tilt(-x, y, sqrt((1 - x * x - y * y).coerceAtLeast(0.0)), Surface.ROTATION_0)
            }
            EtaWorkshopSource.Media -> Obj(mapOf(
                "available" to bool(true), "playing" to bool(playing), "app" to Str("OWL"),
                "title" to Str("Orbit"), "artist" to Str("Eta"), "album" to Str("Luna"),
                "position" to Num(position * 2.0), "duration" to Num(200.0), "art" to Null,
                "canSeek" to bool(false), "actions" to Lst(emptyList()), "speed" to Num(1.0),
            ))
            EtaWorkshopSource.Device -> Obj(mapOf(
                "model" to Str("OWL"), "maker" to Str("Eta"), "android" to Str(android),
                "sdk" to Num(sdk.toDouble()), "soc" to Str(""),
            ))
        } }
}
