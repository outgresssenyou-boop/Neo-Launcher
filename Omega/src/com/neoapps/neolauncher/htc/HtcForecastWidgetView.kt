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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.neoapps.neolauncher.NeoLauncher
import java.util.EnumMap
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Native HTC Sense-inspired 4-day weather forecast widget rendered directly
 * inside Neo Launcher. Tapping refreshes forecast data and plays the live
 * fullscreen weather effect overlay on the home screen.
 */
class HtcForecastWidgetView(context: Context) : View(context), HtcWeatherRepository.Listener {

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(2.5f * density, 0f, 1.2f * density, Color.argb(170, 0, 0, 0))
    }

    private val bgRect = RectF()
    private val iconRect = RectF()
    private val iconCache = EnumMap<HtcWeatherScene, Bitmap>(HtcWeatherScene::class.java)

    private var currentPlace: HtcPlaceOption = HtcWeatherRepository.currentPlace()
    private var currentWeather: HtcWeatherInfo? = HtcWeatherRepository.getCachedWeather(context)

    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var movedBeyondSlop = false

    init {
        setWillNotDraw(false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        HtcWeatherRepository.addListener(context, this)
    }

    override fun onDetachedFromWindow() {
        HtcWeatherRepository.removeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onHtcWeatherUpdated(place: HtcPlaceOption, weather: HtcWeatherInfo?) {
        currentPlace = place
        currentWeather = weather
        invalidate()
    }

    override fun onHtcAppearanceChanged() {
        invalidate()
    }

    private fun iconFor(scene: HtcWeatherScene): Bitmap {
        val existing = iconCache[scene]
        if (existing != null && !existing.isRecycled) return existing
        val created = HtcArtRenderer.renderWeatherArt(scene, 112, 84)
        iconCache[scene] = created
        return created
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val transparency = HtcWeatherRepository.currentTransparency()
        val bgAlpha = ((1f - transparency) * 195f).roundToInt().coerceIn(0, 210)
        if (bgAlpha > 2) {
            val inset = 2f * density
            bgRect.set(inset, inset, w - inset, h - inset)
            bgPaint.color = Color.argb(bgAlpha, 14, 20, 30)
            canvas.drawRoundRect(bgRect, 20f * density, 20f * density, bgPaint)
            bgPaint.style = Paint.Style.STROKE
            bgPaint.strokeWidth = 1f * density
            bgPaint.color = Color.argb((bgAlpha * 0.45f).roundToInt(), 255, 255, 255)
            canvas.drawRoundRect(bgRect, 20f * density, 20f * density, bgPaint)
            bgPaint.style = Paint.Style.FILL
        }

        val padH = (w * 0.045f).coerceIn(10f * density, 18f * density)
        val padV = (h * 0.08f).coerceIn(8f * density, 14f * density)
        val headerH = (h * 0.22f).coerceIn(22f * density, 34f * density)

        // Header: place name + current summary
        val headerBaseline = padV + headerH * 0.70f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textPaint.textSize = (headerH * 0.62f).coerceIn(12f * density, 17f * density)
        textPaint.color = Color.WHITE
        canvas.drawText(currentPlace.label, padH, headerBaseline, textPaint)

        val currentSummary = currentWeather?.let {
            "${weatherCodeLabel(it.code)} ${it.temp.roundToInt()}°"
        } ?: "取得中…"
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = (headerH * 0.52f).coerceIn(11f * density, 14.5f * density)
        textPaint.color = Color.argb(235, 232, 240, 252)
        canvas.drawText(currentSummary, w - padH, headerBaseline, textPaint)

        // Subtle divider below header
        val dividerY = padV + headerH + 2f * density
        bgPaint.color = Color.argb(65, 255, 255, 255)
        canvas.drawRect(padH, dividerY, w - padH, dividerY + 1f * density, bgPaint)

        // 4 equal forecast columns
        val colsTop = dividerY + 4f * density
        val colsBottom = h - padV
        val colsH = (colsBottom - colsTop).coerceAtLeast(36f * density)
        val colW = (w - padH * 2f) / 4f
        val days = currentWeather?.daily.orEmpty()

        for (i in 0 until 4) {
            val day = days.getOrNull(i)
            val cx = padH + colW * (i + 0.5f)
            val dayLabel = day?.dayLabel ?: when (i) {
                0 -> "今日"
                1 -> "明日"
                else -> "+${i}日"
            }

            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textSize = (colsH * 0.17f).coerceIn(10f * density, 13.5f * density)
            textPaint.color = Color.WHITE
            canvas.drawText(dayLabel, cx, colsTop + colsH * 0.17f, textPaint)

            val scene = day?.let { weatherSceneFor(it.code, isDay = true) } ?: HtcWeatherScene.PARTLY_CLOUDY
            val iconH = (colsH * 0.42f).coerceAtMost(colW * 0.65f)
            val iconW = iconH * (112f / 84f)
            val iconCy = colsTop + colsH * 0.47f
            iconRect.set(cx - iconW * 0.5f, iconCy - iconH * 0.5f, cx + iconW * 0.5f, iconCy + iconH * 0.5f)
            canvas.drawBitmap(iconFor(scene), null, iconRect, bitmapPaint)

            val hiLo = if (day?.maxTemp != null && day.minTemp != null) {
                "${day.maxTemp.roundToInt()}°/${day.minTemp.roundToInt()}°"
            } else {
                "--°/--°"
            }
            textPaint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textPaint.textSize = (colsH * 0.16f).coerceIn(10f * density, 13f * density)
            textPaint.color = Color.WHITE
            canvas.drawText(hiLo, cx, colsTop + colsH * 0.80f, textPaint)

            val popText = day?.precipProb?.let { "${it}%" } ?: ""
            if (popText.isNotEmpty()) {
                textPaint.typeface = Typeface.DEFAULT
                textPaint.textSize = (colsH * 0.135f).coerceIn(9f * density, 11.5f * density)
                textPaint.color = Color.rgb(152, 218, 255)
                canvas.drawText(popText, cx, colsTop + colsH * 0.96f, textPaint)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downTimeMs = event.eventTime
                movedBeyondSlop = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                    movedBeyondSlop = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val tapDuration = event.eventTime - downTimeMs
                if (!movedBeyondSlop && tapDuration < ViewConfiguration.getLongPressTimeout()) {
                    HtcWeatherRepository.refreshNow(context, force = true)
                    if (HtcWeatherRepository.isTapEffectEnabled()) {
                        val launcher = runCatching { NeoLauncher.getLauncher(context) }.getOrNull()
                        val scene = currentWeather?.let { weatherSceneFor(it.code, it.isDay) }
                        launcher?.playHtcWeatherEffect(scene)
                    }
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                movedBeyondSlop = true
            }
        }
        return super.onTouchEvent(event)
    }
}
