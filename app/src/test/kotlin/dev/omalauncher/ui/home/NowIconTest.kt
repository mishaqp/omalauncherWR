package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class NowIconTest {
    @Test fun skyAndVisibility() {
        assertEquals(NowGlyph.Sun, nowWeatherGlyph(0))
        for (code in listOf(1, 2)) assertEquals(NowGlyph.PartlyCloudy, nowWeatherGlyph(code))
        assertEquals(NowGlyph.Cloud, nowWeatherGlyph(3))
        for (code in listOf(45, 48)) assertEquals(NowGlyph.Fog, nowWeatherGlyph(code))
    }

    @Test fun precipitationAndThunderstorms() {
        for (code in listOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82)) {
            assertEquals(NowGlyph.Rain, nowWeatherGlyph(code))
        }
        for (code in listOf(71, 73, 75, 77, 85, 86)) assertEquals(NowGlyph.Snow, nowWeatherGlyph(code))
        for (code in listOf(95, 96, 99)) assertEquals(NowGlyph.Storm, nowWeatherGlyph(code))
    }

    @Test fun unknownForecastNeverSuggestsActualConditions() {
        for (code in listOf(null, -1, 4, 44, 58, 84, 98, 100)) assertEquals(NowGlyph.Weather, nowWeatherGlyph(code))
    }
}
