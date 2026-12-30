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
import android.os.Handler
import android.os.Looper
import com.neoapps.neolauncher.preferences.NeoPrefs
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared in-process repository powering all built-in HTC Sense-style widgets
 * and fullscreen weather overlays inside Neo Launcher.
 *
 * Handles JSON caching, background Open-Meteo refresh, settings propagation,
 * and unlock flip/effect coordination with zero RemoteViews IPC overhead.
 */
object HtcWeatherRepository {

    interface Listener {
        fun onHtcWeatherUpdated(place: HtcPlaceOption, weather: HtcWeatherInfo?)
        fun onHtcAppearanceChanged() {}
        fun onHtcUnlockFlipRequested() {}
    }

    private const val CACHE_PREFS = "htc_sense_weather_cache"
    private const val KEY_WEATHER_JSON = "weather_json"
    private const val KEY_WEATHER_PLACE_ID = "weather_place_id"
    private const val KEY_LAST_FETCH_MS = "last_fetch_ms"
    private const val STALE_MS = 15L * 60L * 1000L
    private const val FORCE_REFRESH_COOLDOWN_MS = 3_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val isFetching = AtomicBoolean(false)

    @Volatile
    private var cachedWeather: HtcWeatherInfo? = null

    @Volatile
    private var cachedPlaceId: String? = null

    @Volatile
    private var lastFetchMs: Long = 0L

    @Volatile
    private var lastForceAttemptMs: Long = 0L

    @Volatile
    private var pendingPreviewScene: HtcWeatherScene? = null

    fun currentPlace(): HtcPlaceOption {
        val placeId = runCatching { NeoPrefs.getInstance().htcPlaceId.getValue() }
            .getOrDefault(HTC_DEFAULT_PLACE_ID)
        return findHtcPlaceById(placeId)
    }

    /** Returns transparency fraction in [0f, 1f], where 0f = solid dark glass, 1f = fully clear. */
    fun currentTransparency(): Float =
        runCatching { NeoPrefs.getInstance().htcWidgetTransparency.getValue() }
            .getOrDefault(0.80f)
            .coerceIn(0f, 1f)

    fun isTapEffectEnabled(): Boolean =
        runCatching { NeoPrefs.getInstance().htcTapEffect.getValue() }
            .getOrDefault(true)

    fun isUnlockEffectEnabled(): Boolean =
        runCatching { NeoPrefs.getInstance().htcUnlockEffect.getValue() }
            .getOrDefault(true)

    fun addListener(context: Context, listener: Listener) {
        ensureCacheLoaded(context)
        listeners.add(listener)
        val place = currentPlace()
        val weather = getCachedWeather(context, place.id)
        listener.onHtcWeatherUpdated(place, weather)
        refreshIfStale(context)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun getCachedWeather(context: Context, placeId: String = currentPlace().id): HtcWeatherInfo? {
        ensureCacheLoaded(context)
        return if (cachedPlaceId == placeId) cachedWeather else null
    }

    fun currentScene(context: Context): HtcWeatherScene {
        val weather = getCachedWeather(context)
        return if (weather != null) {
            weatherSceneFor(weather.code, weather.isDay)
        } else {
            HtcWeatherScene.SUNNY_DAY
        }
    }

    fun refreshIfStale(context: Context) {
        val place = currentPlace()
        val now = System.currentTimeMillis()
        val needsFetch = cachedPlaceId != place.id ||
            cachedWeather == null ||
            (now - lastFetchMs) >= STALE_MS
        if (needsFetch) {
            refreshNow(context, force = false)
        }
    }

    fun refreshNow(context: Context, force: Boolean = true, bypassCooldown: Boolean = false) {
        val appContext = context.applicationContext
        val place = currentPlace()
        val now = System.currentTimeMillis()
        val placeChanged = cachedPlaceId != place.id
        if (force && !bypassCooldown && !placeChanged && (now - lastForceAttemptMs) < FORCE_REFRESH_COOLDOWN_MS) {
            return
        }
        if (!isFetching.compareAndSet(false, true)) return
        if (force) {
            lastForceAttemptMs = now
        }

        kotlin.concurrent.thread(name = "neo-htc-weather-fetch") {
            try {
                val fetched = fetchOpenMeteoWeather(place.lat, place.lon)
                if (fetched != null) {
                    saveCache(appContext, place.id, fetched)
                    mainHandler.post {
                        listeners.forEach { it.onHtcWeatherUpdated(place, fetched) }
                    }
                } else {
                    val existing = getCachedWeather(appContext, place.id)
                    mainHandler.post {
                        listeners.forEach { it.onHtcWeatherUpdated(place, existing) }
                    }
                }
            } finally {
                isFetching.set(false)
            }
        }
    }

    fun onLocationChanged(context: Context) {
        val place = currentPlace()
        val existing = getCachedWeather(context, place.id)
        mainHandler.post {
            listeners.forEach { it.onHtcWeatherUpdated(place, existing) }
        }
        refreshNow(context, force = true, bypassCooldown = true)
    }

    fun notifyAppearanceChanged() {
        mainHandler.post {
            listeners.forEach { it.onHtcAppearanceChanged() }
        }
    }

    fun notifyFlipOnUnlock() {
        mainHandler.post {
            listeners.forEach { it.onHtcUnlockFlipRequested() }
        }
    }

    fun hasActiveWidgets(): Boolean = listeners.isNotEmpty()

    fun requestPreviewScene(scene: HtcWeatherScene?) {
        pendingPreviewScene = scene
    }

    fun consumePreviewScene(): HtcWeatherScene? {
        val scene = pendingPreviewScene
        pendingPreviewScene = null
        return scene
    }

    private fun ensureCacheLoaded(context: Context) {
        if (cachedPlaceId != null) return
        val prefs = context.applicationContext
            .getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
        val placeId = prefs.getString(KEY_WEATHER_PLACE_ID, null)
        val json = prefs.getString(KEY_WEATHER_JSON, null)
        val fetchedAt = prefs.getLong(KEY_LAST_FETCH_MS, 0L)
        if (placeId != null && !json.isNullOrEmpty()) {
            cachedPlaceId = placeId
            cachedWeather = deserializeWeatherInfo(json)
            lastFetchMs = fetchedAt
        }
    }

    private fun saveCache(context: Context, placeId: String, info: HtcWeatherInfo) {
        val now = System.currentTimeMillis()
        cachedPlaceId = placeId
        cachedWeather = info
        lastFetchMs = now
        context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WEATHER_PLACE_ID, placeId)
            .putString(KEY_WEATHER_JSON, serializeWeatherInfo(info))
            .putLong(KEY_LAST_FETCH_MS, now)
            .apply()
    }
}
