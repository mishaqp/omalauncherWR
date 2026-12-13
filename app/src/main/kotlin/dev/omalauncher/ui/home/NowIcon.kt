package dev.omalauncher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.Palette

private const val CALENDAR = "M6 4.5H18Q21 4.5 21 7.5V18Q21 21 18 21H6Q3 21 3 18V7.5Q3 4.5 6 4.5ZM7.5 2V7M16.5 2V7M3 10H21"
private const val CLOUD = "M6.5 14C.7 14 .7 5.6 6.7 5.6C8.7 .3 16.8 1.3 17.4 7C23.3 6.5 23.3 14 18 14"

internal enum class NowGlyph(val outline: String) {
    Date(CALENDAR + "M7.5 14H8M12 14H12.5M16.5 14H17M7.5 17.5H8M12 17.5H12.5"),
    Event(CALENDAR + "M8.5 15.3L11 17.8L15.6 13.2"),
    Battery("M5 6.5H16Q19 6.5 19 9.5V14.5Q19 17.5 16 17.5H5Q2 17.5 2 14.5V9.5Q2 6.5 5 6.5ZM22 10V14M6 10V14M9.5 10V14"),
    Alarm("M20 13A8 8 0 1 1 4 13A8 8 0 1 1 20 13ZM12 9V13L15 14.7M2.5 6L6 2.5M18 2.5L21.5 6M6.5 19L4.5 21.5M17.5 19L19.5 21.5"),
    Sun("M17 12A5 5 0 1 1 7 12A5 5 0 1 1 17 12ZM12 2V4M12 20V22M2 12H4M20 12H22M5 5L6.5 6.5M17.5 17.5L19 19M5 19L6.5 17.5M17.5 6.5L19 5"),
    Cloud("M6.5 18C.6 18 .6 9 6.5 9C8.4 3.2 17 4.6 17.5 10.5C23.4 10.2 23.4 18 18 18Z"),
    PartlyCloudy(
        "M5.5 12A4.3 4.3 0 0 1 13 8M9 2V3.5M2 9H3.5M4 4L5 5M14 4L13 5" +
            "M8 20C3.3 20 3.3 13 8.3 13C10.2 7.7 18 8.7 18.3 14C23.3 14 23.3 20 18 20Z",
    ),
    Fog(CLOUD + "ZM3 17.5H16M8 21H21"),
    Rain(CLOUD + "ZM7 17.5L5.5 20.5M12.5 17.5L10.5 22M18 17.5L16.5 20.5"),
    Snow("M12 2V22M9 4L12 7L15 4M9 20L12 17L15 20M3.3 7L20.7 17M3.3 17L20.7 7M3.8 10.5L7.7 9.5L6.7 5.6" +
        "M17.3 18.4L16.3 14.5L20.2 13.5M3.8 13.5L7.7 14.5L6.7 18.4M17.3 5.6L16.3 9.5L20.2 10.5"),
    Storm(CLOUD + "M13 10L9 16H15L11 22"),
    Weather("M8 13V5A3 3 0 0 1 14 5V13A5 5 0 1 1 8 13ZM11 10V17M18 5H21M18 9H20"),
}

internal fun nowWeatherGlyph(code: Int?): NowGlyph = when (code) {
    0 -> NowGlyph.Sun
    1, 2 -> NowGlyph.PartlyCloudy
    3 -> NowGlyph.Cloud
    45, 48 -> NowGlyph.Fog
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> NowGlyph.Rain
    71, 73, 75, 77, 85, 86 -> NowGlyph.Snow
    95, 96, 99 -> NowGlyph.Storm
    else -> NowGlyph.Weather
}

private val line = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
internal fun NowIcon(icon: NowGlyph) {
    val accent = Palette.accent
    val outline = remember(icon) { PathParser().parsePathString(icon.outline).toPath() }
    Canvas(Modifier.size(20.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) { drawPath(outline, accent, style = line) }
    }
}
