/*
 * This file is part of Neo Launcher
 * Copyright (c) 2026   Neo Launcher Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.neoapps.neolauncher.htc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtcSenseWidgetsTest {

    @Test
    fun weatherSceneMappingRespectsDayNightAndConditionCodes() {
        assertEquals(HtcWeatherScene.SUNNY_DAY, weatherSceneFor(0, isDay = true))
        assertEquals(HtcWeatherScene.CLEAR_NIGHT, weatherSceneFor(0, isDay = false))
        assertEquals(HtcWeatherScene.PARTLY_CLOUDY, weatherSceneFor(2, isDay = true))
        assertEquals(HtcWeatherScene.CLOUDY, weatherSceneFor(2, isDay = false))
        assertEquals(HtcWeatherScene.CLOUDY, weatherSceneFor(3, isDay = true))
        assertEquals(HtcWeatherScene.RAIN, weatherSceneFor(63, isDay = true))
        assertEquals(HtcWeatherScene.SNOW, weatherSceneFor(73, isDay = false))
        assertEquals(HtcWeatherScene.THUNDERSTORM, weatherSceneFor(95, isDay = true))
    }

    @Test
    fun openMeteo4DayForecastParsesAndRoundTripsThroughJson() {
        val sampleJson = """
            {
              "current": {
                "temperature_2m": 13.4,
                "weather_code": 61,
                "is_day": 1
              },
              "daily": {
                "time": ["2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02"],
                "weather_code": [61, 2, 0, 71],
                "temperature_2m_max": [15.2, 12.8, 10.1, 7.5],
                "temperature_2m_min": [6.3, 4.1, 2.0, -0.4],
                "precipitation_probability_max": [75, 20, 10, 60]
              }
            }
        """.trimIndent()

        val parsed = parseOpenMeteoResponse(sampleJson)
        assertNotNull(parsed)
        parsed!!
        assertEquals(13.4, parsed.temp, 0.01)
        assertEquals(61, parsed.code)
        assertTrue(parsed.isDay)
        assertEquals(4, parsed.daily.size)
        assertEquals("今日", parsed.daily[0].dayLabel)
        assertEquals(75, parsed.daily[0].precipProb)
        assertEquals(HtcWeatherScene.SNOW, weatherSceneFor(parsed.daily[3].code, isDay = true))

        val restored = deserializeWeatherInfo(serializeWeatherInfo(parsed))
        assertEquals(parsed, restored)
    }

    @Test
    fun clockPairBoundsLockExactPortraitRatioAcrossWideAndTallContainers() {
        val expectedCardAspect = HtcArtRenderer.CARD_W.toFloat() / HtcArtRenderer.CARD_H.toFloat()

        // Wide container: height constrains pair, symmetrically inset horizontally
        val wide = HtcArtRenderer.computeClockPairBounds(0f, 0f, 1000f, 256f)
        assertEquals(expectedCardAspect, wide.leftCard.width / wide.leftCard.height, 0.002f)
        assertEquals(expectedCardAspect, wide.rightCard.width / wide.rightCard.height, 0.002f)
        assertEquals(wide.leftCard.left, 1000f - wide.rightCard.right, 0.5f)

        // Tall container: width constrains pair, symmetrically inset vertically
        val tall = HtcArtRenderer.computeClockPairBounds(0f, 0f, 454f, 600f)
        assertEquals(expectedCardAspect, tall.leftCard.width / tall.leftCard.height, 0.002f)
        assertEquals(tall.leftCard.top, 600f - tall.leftCard.bottom, 0.5f)
    }

    @Test
    fun windshieldWiperArcClearsDropsStrictlyInsideSweptAngle() {
        assertTrue(
            HtcArtRenderer.isDropletWiped(
                distFromPivot = 400f,
                wiperRadius = 600f,
                angleDeg = -60f,
                maxClearedLeftDeg = -90f,
            ),
        )
        assertFalse(
            HtcArtRenderer.isDropletWiped(
                distFromPivot = 400f,
                wiperRadius = 600f,
                angleDeg = -110f,
                maxClearedLeftDeg = -90f,
            ),
        )
        assertFalse(
            HtcArtRenderer.isDropletWiped(
                distFromPivot = 620f,
                wiperRadius = 600f,
                angleDeg = -60f,
                maxClearedLeftDeg = -150f,
            ),
        )
    }

    @Test
    fun placeLookupDefaultsToFujiidera() {
        assertEquals("藤井寺", findHtcPlaceById(null).label)
        assertEquals("藤井寺", findHtcPlaceById("unknown").label)
        assertEquals("東京", findHtcPlaceById("tokyo").label)
    }

    @Test
    fun clockShellLayoutCompactsVerticallyOnTallContainers() {
        val density = 3f
        val layout = HtcArtRenderer.computeClockShellLayout(1080f, 1200f, density)
        val expectedCardAspect = HtcArtRenderer.CARD_W.toFloat() / HtcArtRenderer.CARD_H.toFloat()
        assertEquals(expectedCardAspect, layout.leftCard.width / layout.leftCard.height, 0.005f)
        // Shell must NOT stretch to full 1200px tall; it stays compact and centered vertically
        assertTrue(layout.shell.height < 900f)
        assertEquals(layout.shell.top, 1200f - layout.shell.bottom, 1f)
        // Info bar stays tightly below cards
        assertTrue(layout.infoBottom - layout.infoTop < 210f)
    }
}
