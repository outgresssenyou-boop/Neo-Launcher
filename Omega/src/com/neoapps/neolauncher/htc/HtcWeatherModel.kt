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

import android.content.Context
import com.android.launcher3.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

data class HtcPlaceOption(
    val id: String,
    val label: String,
    val detail: String,
    val lat: Double,
    val lon: Double,
)

val HTC_PRESET_PLACES: List<HtcPlaceOption> = listOf(
    HtcPlaceOption("fujiidera", "藤井寺", "大阪府", 34.57, 135.59),
    HtcPlaceOption("osaka", "大阪", "大阪府", 34.6937, 135.5023),
    HtcPlaceOption("tokyo", "東京", "東京都", 35.6762, 139.6503),
    HtcPlaceOption("yokohama", "横浜", "神奈川県", 35.4437, 139.6380),
    HtcPlaceOption("nagoya", "名古屋", "愛知県", 35.1815, 136.9066),
    HtcPlaceOption("kyoto", "京都", "京都府", 35.0116, 135.7681),
    HtcPlaceOption("fukuoka", "福岡", "福岡県", 33.5904, 130.4017),
    HtcPlaceOption("sapporo", "札幌", "北海道", 43.0618, 141.3545),
    HtcPlaceOption("sendai", "仙台", "宮城県", 38.2682, 140.8694),
    HtcPlaceOption("naha", "那覇", "沖縄県", 26.2124, 127.6809),
)

const val HTC_DEFAULT_PLACE_ID = "fujiidera"

fun findHtcPlaceById(id: String?): HtcPlaceOption =
    HTC_PRESET_PLACES.firstOrNull { it.id == id } ?: HTC_PRESET_PLACES.first()

fun htcPlaceEntriesMap(): Map<String, String> =
    HTC_PRESET_PLACES.associate { it.id to "${it.label} (${it.detail})" }

/** High-level weather visual scene driving both widget art and fullscreen effects. */
enum class HtcWeatherScene(val id: String, val labelRes: Int) {
    SUNNY_DAY("sunny_day", R.string.htc_scene_sunny),
    PARTLY_CLOUDY("partly_cloudy", R.string.htc_scene_partly_cloudy),
    CLOUDY("cloudy", R.string.htc_scene_cloudy),
    RAIN("rain", R.string.htc_scene_rain),
    THUNDERSTORM("thunderstorm", R.string.htc_scene_thunderstorm),
    SNOW("snow", R.string.htc_scene_snow),
    CLEAR_NIGHT("clear_night", R.string.htc_scene_clear_night);

    companion object {
        const val PREVIEW_NONE_ID = "none"

        fun fromId(id: String?): HtcWeatherScene? =
            entries.firstOrNull { it.id == id || it.name == id }

        fun previewEntriesMap(context: Context): Map<String, String> = buildMap {
            put(PREVIEW_NONE_ID, context.getString(R.string.htc_scene_preview_prompt))
            HtcWeatherScene.entries.forEach { scene ->
                put(scene.id, context.getString(scene.labelRes))
            }
        }
    }
}

@Serializable
data class HtcDailyForecast(
    val dateIso: String,
    val dayLabel: String,
    val code: Int,
    val maxTemp: Double? = null,
    val minTemp: Double? = null,
    val precipProb: Int? = null,
)

@Serializable
data class HtcWeatherInfo(
    val temp: Double,
    val code: Int,
    val maxTemp: Double? = null,
    val minTemp: Double? = null,
    val precipProb: Int? = null,
    val isDay: Boolean = true,
    val daily: List<HtcDailyForecast> = emptyList(),
)

private val htcWeatherJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun weatherSceneFor(code: Int, isDay: Boolean = true): HtcWeatherScene = when (code) {
    0, 1 -> if (isDay) HtcWeatherScene.SUNNY_DAY else HtcWeatherScene.CLEAR_NIGHT
    2 -> if (isDay) HtcWeatherScene.PARTLY_CLOUDY else HtcWeatherScene.CLOUDY
    3, 45, 48 -> HtcWeatherScene.CLOUDY
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> HtcWeatherScene.RAIN
    71, 73, 75, 77, 85, 86 -> HtcWeatherScene.SNOW
    95, 96, 99 -> HtcWeatherScene.THUNDERSTORM
    else -> if (isDay) HtcWeatherScene.PARTLY_CLOUDY else HtcWeatherScene.CLEAR_NIGHT
}

fun weatherCodeLabel(code: Int): String = when (code) {
    0 -> "快晴"
    1 -> "晴れ"
    2 -> "晴れ時々曇り"
    3 -> "曇り"
    45, 48 -> "霧"
    51, 53, 55 -> "霧雨"
    56, 57 -> "着氷性の霧雨"
    61 -> "小雨"
    63 -> "雨"
    65 -> "大雨"
    66, 67 -> "着氷性の雨"
    71 -> "小雪"
    73 -> "雪"
    75 -> "大雪"
    77 -> "霧雪"
    80, 81 -> "にわか雨"
    82 -> "激しいにわか雨"
    85, 86 -> "にわか雪"
    95 -> "雷雨"
    96, 99 -> "雹を伴う雷雨"
    else -> "不明"
}

/** Formats ISO date (yyyy-MM-dd) into Japanese weekday label (今日 / 月 / 火 ...). */
internal fun forecastDayLabel(dateIso: String, index: Int): String {
    if (index == 0) return "今日"
    val parsed = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return "+${index}日"
    return parsed.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.JAPAN)
}

/** Pure JSON parser for Open-Meteo 4-day forecast responses (unit-testable). */
internal fun parseOpenMeteoResponse(text: String): HtcWeatherInfo? = runCatching {
    val root = htcWeatherJson.parseToJsonElement(text).jsonObject
    val current = root["current"]?.jsonObject ?: return@runCatching null
    val daily = root["daily"]?.jsonObject
    val temp = current["temperature_2m"]?.jsonPrimitive?.doubleOrNull ?: return@runCatching null
    if (!temp.isFinite()) return@runCatching null
    val code = current["weather_code"]?.jsonPrimitive?.intOrNull ?: return@runCatching null
    val isDay = (current["is_day"]?.jsonPrimitive?.intOrNull ?: 1) != 0

    fun dailyDouble(name: String, idx: Int): Double? {
        val arr = daily?.get(name)?.jsonArray ?: return null
        return arr.getOrNull(idx)?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() }
    }

    fun dailyInt(name: String, idx: Int): Int? {
        val arr = daily?.get(name)?.jsonArray ?: return null
        return arr.getOrNull(idx)?.jsonPrimitive?.intOrNull
    }

    val dates = daily?.get("time")?.jsonArray
    val dayCount = minOf(dates?.size ?: 0, 4)
    val forecasts = mutableListOf<HtcDailyForecast>()
    for (i in 0 until dayCount) {
        val iso = dates?.getOrNull(i)?.jsonPrimitive?.content.orEmpty()
        forecasts += HtcDailyForecast(
            dateIso = iso,
            dayLabel = forecastDayLabel(iso, i),
            code = dailyInt("weather_code", i) ?: code,
            maxTemp = dailyDouble("temperature_2m_max", i),
            minTemp = dailyDouble("temperature_2m_min", i),
            precipProb = dailyDouble("precipitation_probability_max", i)?.roundToInt(),
        )
    }

    HtcWeatherInfo(
        temp = temp,
        code = code,
        maxTemp = dailyDouble("temperature_2m_max", 0),
        minTemp = dailyDouble("temperature_2m_min", 0),
        precipProb = dailyDouble("precipitation_probability_max", 0)?.roundToInt(),
        isDay = isDay,
        daily = forecasts,
    )
}.getOrNull()

/** Fetches current weather + 4-day forecast from Open-Meteo (no API key). */
fun fetchOpenMeteoWeather(lat: Double, lon: Double): HtcWeatherInfo? = runCatching {
    val url = URL(
        "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min," +
            "precipitation_probability_max" +
            "&forecast_days=4&timezone=auto",
    )
    val conn = url.openConnection() as HttpURLConnection
    conn.connectTimeout = 5000
    conn.readTimeout = 5000
    try {
        if (conn.responseCode != HttpURLConnection.HTTP_OK) {
            return@runCatching null
        }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        parseOpenMeteoResponse(text)
    } finally {
        conn.disconnect()
    }
}.getOrNull()

internal fun serializeWeatherInfo(info: HtcWeatherInfo): String =
    htcWeatherJson.encodeToString(info)

internal fun deserializeWeatherInfo(json: String): HtcWeatherInfo? = runCatching {
    val info = htcWeatherJson.decodeFromString<HtcWeatherInfo>(json)
    info.takeIf { it.temp.isFinite() }
}.getOrNull()

fun weatherSummarySubline(w: HtcWeatherInfo?): String {
    if (w == null) return "取得中…"
    val parts = mutableListOf(weatherCodeLabel(w.code))
    if (w.maxTemp != null && w.minTemp != null) {
        parts += "${w.maxTemp.roundToInt()}°/${w.minTemp.roundToInt()}°"
    }
    if (w.precipProb != null) {
        parts += "${w.precipProb}%"
    }
    return parts.joinToString("  ")
}
