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

package com.neoapps.neolauncher.liquid

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Marker interface for views hosted inside workspace / AppWidgetHostView trees that need
 * invalidation during workspace horizontal scroll to keep AGSL refraction locked to the wallpaper.
 */
interface LiquidGlassInvalidatable

/**
 * Base view for Neo Launcher's built-in resizable Liquid Glass custom widgets.
 *
 * Draws an AGSL [LiquidGlassSurfacePainter.Mode.PLATE] rounded surface aligned to screen
 * coordinates, listens for live wallpaper/opacity updates, and delegates foreground content
 * drawing to [onDrawLiquidContent].
 */
abstract class LiquidGlassPlateView(context: Context) :
    View(context),
    LiquidGlassInvalidatable,
    LiquidGlassBackdropManager.Listener {

    private val platePainter = LiquidGlassSurfacePainter(LiquidGlassSurfacePainter.Mode.PLATE)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val winLoc = IntArray(2)
    protected val plateRect = RectF()
    private var lastScrimTop = Float.NaN
    private var lastScrimBottom = Float.NaN

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        activeWidgetCount.incrementAndGet()
        LiquidGlassBackdropManager.addListener(this)
        LiquidGlassBackdropManager.ensureLoadedAsync(context)
    }

    override fun onDetachedFromWindow() {
        LiquidGlassBackdropManager.removeListener(this)
        activeWidgetCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        super.onDetachedFromWindow()
    }

    override fun onLiquidBackdropChanged() {
        invalidate()
    }

    protected open fun plateTintColor(): Int = 0xFF141C2B.toInt()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val inset = 5f * density
        val pLeft = inset
        val pTop = inset
        val pW = (w - inset * 2f).coerceAtLeast(16f)
        val pH = (h - inset * 2f).coerceAtLeast(16f)
        val corner = (min(pW, pH) * 0.22f).coerceIn(18f * density, 30f * density)

        plateRect.set(pLeft, pTop, pLeft + pW, pTop + pH)
        getLocationInWindow(winLoc)

        platePainter.draw(
            canvas = canvas,
            left = pLeft,
            top = pTop,
            width = pW,
            height = pH,
            cornerRadiusPx = corner,
            windowOriginX = winLoc[0] + pLeft,
            windowOriginY = winLoc[1] + pTop,
            opacity = LiquidGlassConfig.getGlassOpacity(),
            tintColor = plateTintColor(),
        )

        // Subtle dark-tinted veil inside the glass plate so crisp white typography remains
        // effortlessly legible even over bright wallpaper highlights.
        if (lastScrimTop != pTop || lastScrimBottom != pTop + pH) {
            scrimPaint.shader = LinearGradient(
                0f, pTop, 0f, pTop + pH,
                intArrayOf(
                    Color.argb(38, 8, 12, 20),
                    Color.argb(62, 6, 10, 18),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
            lastScrimTop = pTop
            lastScrimBottom = pTop + pH
        }
        canvas.drawRoundRect(plateRect, corner, corner, scrimPaint)

        val saveCount = canvas.save()
        canvas.clipRect(plateRect)
        onDrawLiquidContent(canvas, plateRect, density)
        canvas.restoreToCount(saveCount)
    }

    protected abstract fun onDrawLiquidContent(canvas: Canvas, plate: RectF, density: Float)

    companion object {
        private val activeWidgetCount = AtomicInteger(0)

        @JvmStatic
        fun hasAttachedWidgets(): Boolean = activeWidgetCount.get() > 0
    }
}

/**
 * Shared local storage for Liquid Glass Memo, AI Panel, and Weather custom widgets.
 */
object LiquidWidgetStore {
    private const val PREFS_NAME = "neo_liquid_widgets_prefs"
    private const val KEY_MEMO_TITLE_PREFIX = "memo_title_"
    private const val KEY_MEMO_BODY_PREFIX = "memo_body_"
    private const val KEY_AI_TITLE = "ai_title"
    private const val KEY_AI_PROMPT = "ai_prompt"
    private const val KEY_AI_ANSWER = "ai_answer"
    private const val KEY_AI_UPDATED_AT = "ai_updated_at"
    private const val KEY_AI_API_KEY = "ai_gemini_api_key"
    private const val KEY_AI_INCLUDE_WEATHER = "ai_include_weather"
    private const val KEY_WEATHER_TAP_URL = "weather_tap_url"

    interface ChangeListener {
        fun onLiquidWidgetDataChanged()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<ChangeListener>()

    fun addListener(listener: ChangeListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: ChangeListener) {
        listeners.remove(listener)
    }

    private fun notifyChanged() {
        mainHandler.post {
            listeners.forEach { it.onLiquidWidgetDataChanged() }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun memoSlotKey(widgetId: Int): String =
        if (widgetId > 0) widgetId.toString() else "default"

    fun getMemoTitle(context: Context, widgetId: Int, fallback: String): String {
        val sp = prefs(context)
        val exact = sp.getString(KEY_MEMO_TITLE_PREFIX + memoSlotKey(widgetId), null)
        if (!exact.isNullOrBlank()) return exact
        val def = sp.getString(KEY_MEMO_TITLE_PREFIX + "default", null)
        return if (!def.isNullOrBlank()) def else fallback
    }

    fun getMemoBody(context: Context, widgetId: Int, fallback: String): String {
        val sp = prefs(context)
        val exact = sp.getString(KEY_MEMO_BODY_PREFIX + memoSlotKey(widgetId), null)
        if (exact != null) return exact
        val def = sp.getString(KEY_MEMO_BODY_PREFIX + "default", null)
        return def ?: fallback
    }

    fun saveMemo(context: Context, widgetId: Int, title: String, body: String) {
        val key = memoSlotKey(widgetId)
        prefs(context).edit()
            .putString(KEY_MEMO_TITLE_PREFIX + key, title.trim())
            .putString(KEY_MEMO_BODY_PREFIX + key, body)
            .apply()
        notifyChanged()
    }

    fun getAiTitle(context: Context, fallback: String): String =
        prefs(context).getString(KEY_AI_TITLE, null)?.takeIf { it.isNotBlank() } ?: fallback

    fun getAiPrompt(context: Context, fallback: String): String =
        prefs(context).getString(KEY_AI_PROMPT, null)?.takeIf { it.isNotBlank() } ?: fallback

    fun getAiAnswer(context: Context, fallback: String): String =
        prefs(context).getString(KEY_AI_ANSWER, null)?.takeIf { it.isNotBlank() } ?: fallback

    fun getAiUpdatedAt(context: Context): String =
        prefs(context).getString(KEY_AI_UPDATED_AT, null).orEmpty()

    fun getAiApiKey(context: Context): String =
        prefs(context).getString(KEY_AI_API_KEY, null).orEmpty().trim()

    fun isAiIncludeWeather(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AI_INCLUDE_WEATHER, true)

    fun saveAiSettings(
        context: Context,
        title: String,
        prompt: String,
        apiKey: String?,
        includeWeather: Boolean,
    ) {
        val editor = prefs(context).edit()
            .putString(KEY_AI_TITLE, title.trim())
            .putString(KEY_AI_PROMPT, prompt.trim())
            .putBoolean(KEY_AI_INCLUDE_WEATHER, includeWeather)
        if (apiKey != null) {
            editor.putString(KEY_AI_API_KEY, apiKey.trim())
        }
        editor.apply()
        notifyChanged()
    }

    fun saveAiAnswer(context: Context, answer: String) {
        val stamp = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        prefs(context).edit()
            .putString(KEY_AI_ANSWER, answer.trim())
            .putString(KEY_AI_UPDATED_AT, stamp)
            .apply()
        notifyChanged()
    }

    fun getWeatherTapUrl(context: Context): String =
        prefs(context).getString(KEY_WEATHER_TAP_URL, null).orEmpty().trim()

    fun saveWeatherTapUrl(context: Context, url: String) {
        prefs(context).edit()
            .putString(KEY_WEATHER_TAP_URL, url.trim())
            .apply()
        notifyChanged()
    }
}

/**
 * Lightweight Gemini REST client (BYOK) for the Liquid Glass AI Panel widget.
 * Uses standard HttpURLConnection + kotlinx.serialization with zero extra dependencies.
 */
object LiquidGeminiClient {
    private const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"

    private val json = Json { ignoreUnknownKeys = true }

    fun query(apiKey: String, prompt: String): Result<String> = runCatching {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "Gemini API key is empty" }

        val bodyJson = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put(
                                "parts",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("text", JsonPrimitive(prompt))
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", JsonPrimitive(0.7))
                    put("maxOutputTokens", JsonPrimitive(256))
                }
            )
        }.toString()

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", key)
        }

        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(bodyJson)
                writer.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            if (code !in 200..299) {
                val errMsg = extractErrorMessage(raw) ?: "HTTP $code"
                throw IllegalStateException(errMsg)
            }
            extractCandidateText(raw)
                ?: throw IllegalStateException("Empty Gemini response")
        } finally {
            conn.disconnect()
        }
    }

    private fun extractCandidateText(raw: String): String? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val candidates = root["candidates"] as? JsonArray ?: return@runCatching null
        val first = candidates.firstOrNull()?.jsonObject ?: return@runCatching null
        val content = first["content"] as? JsonObject ?: return@runCatching null
        val parts = content["parts"] as? JsonArray ?: return@runCatching null
        parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
            .joinToString("\n")
            .trim()
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun extractErrorMessage(raw: String): String? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val err = root["error"] as? JsonObject ?: return@runCatching null
        err["message"]?.jsonPrimitive?.content?.take(120)
    }.getOrNull()
}
