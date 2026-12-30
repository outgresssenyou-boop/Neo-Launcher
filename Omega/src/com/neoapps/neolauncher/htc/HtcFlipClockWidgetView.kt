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

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.AlarmClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateDecelerateInterpolator
import com.neoapps.neolauncher.NeoLauncher
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Native HTC Sense-inspired split-flap flip clock + 3D weather widget view
 * rendered directly inside Neo Launcher with zero RemoteViews IPC limitations.
 *
 * Features:
 * - True 0-second real-time updates via ACTION_TIME_TICK / ACTION_TIME_CHANGED
 * - Hardware-accelerated 3D mechanical split-flap flip animation (Camera + Matrix)
 *   on minute transitions and device unlock
 * - Portrait-locked bright white stacked flip cards (220:256 ratio) with overlapping
 *   procedural 3D weather illustration
 * - Tap upper clock -> system Clock/Alarms; tap weather area -> fullscreen live
 *   weather animation directly on NeoLauncher's DragLayer + background refresh
 */
class HtcFlipClockWidgetView(context: Context) : View(context), HtcWeatherRepository.Listener {

    private class FlapDigitState(initialText: String) {
        var currentText: String = initialText
        var previousText: String = initialText
        var flipProgress: Float = 1f
        var animator: ValueAnimator? = null

        var curTop: Bitmap = HtcArtRenderer.renderFlipHalf(initialText, topHalf = true)
        var curBot: Bitmap = HtcArtRenderer.renderFlipHalf(initialText, topHalf = false)
        var prevTop: Bitmap? = null
        var prevBot: Bitmap? = null

        fun setImmediate(newText: String) {
            if (newText == currentText && flipProgress >= 1f) return
            animator?.cancel()
            recyclePrev()
            curTop.recycle()
            curBot.recycle()
            currentText = newText
            previousText = newText
            curTop = HtcArtRenderer.renderFlipHalf(newText, topHalf = true)
            curBot = HtcArtRenderer.renderFlipHalf(newText, topHalf = false)
            flipProgress = 1f
        }

        fun flipTo(newText: String, fromText: String = currentText, onFrame: () -> Unit) {
            if (newText == fromText) return
            animator?.cancel()
            recyclePrev()
            if (fromText == currentText) {
                prevTop = curTop
                prevBot = curBot
            } else {
                curTop.recycle()
                curBot.recycle()
                prevTop = HtcArtRenderer.renderFlipHalf(fromText, topHalf = true)
                prevBot = HtcArtRenderer.renderFlipHalf(fromText, topHalf = false)
            }
            previousText = fromText
            currentText = newText
            curTop = HtcArtRenderer.renderFlipHalf(newText, topHalf = true)
            curBot = HtcArtRenderer.renderFlipHalf(newText, topHalf = false)
            flipProgress = 0f

            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = FLIP_DURATION_MS
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    flipProgress = anim.animatedValue as Float
                    onFrame()
                }
                start()
            }
        }

        private fun recyclePrev() {
            prevTop?.recycle()
            prevBot?.recycle()
            prevTop = null
            prevBot = null
        }

        fun release() {
            animator?.cancel()
            animator = null
            recyclePrev()
            if (!curTop.isRecycled) curTop.recycle()
            if (!curBot.isRecycled) curBot.recycle()
        }
    }

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val camera = Camera()
    private val flipMatrix = Matrix()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(3f * density, 0f, 1.5f * density, Color.argb(175, 0, 0, 0))
    }

    private val bgRect = RectF()
    private val weatherRect = RectF()
    private val clockHitRect = RectF()
    private val halfSrcRect = Rect(0, 0, HtcArtRenderer.CARD_W, HtcArtRenderer.CARD_H / 2)
    private val halfDstRect = RectF()

    private val dateFormatter = DateTimeFormatter.ofPattern("M月d日 (E)", Locale.JAPAN)

    private var hourState: FlapDigitState
    private var minuteState: FlapDigitState
    private var dateText: String

    private var currentPlace: HtcPlaceOption = HtcWeatherRepository.currentPlace()
    private var currentWeather: HtcWeatherInfo? = HtcWeatherRepository.getCachedWeather(context)
    private var currentScene: HtcWeatherScene = currentWeather?.let { weatherSceneFor(it.code, it.isDay) }
        ?: HtcWeatherScene.SUNNY_DAY
    private var weatherHeroBitmap: Bitmap? = null
    private var cachedHeroScene: HtcWeatherScene? = null

    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var movedBeyondSlop = false

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            syncTime(animate = true)
        }
    }
    private var receiverRegistered = false

    init {
        val now = LocalDateTime.now()
        hourState = FlapDigitState("%02d".format(now.hour))
        minuteState = FlapDigitState("%02d".format(now.minute))
        dateText = now.format(dateFormatter)
        setWillNotDraw(false)
        ensureWeatherBitmap()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
            androidx.core.content.ContextCompat.registerReceiver(
                context,
                timeReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
        HtcWeatherRepository.addListener(context, this)
        syncTime(animate = false)
    }

    override fun onDetachedFromWindow() {
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(timeReceiver) }
            receiverRegistered = false
        }
        hourState.animator?.cancel()
        minuteState.animator?.cancel()
        HtcWeatherRepository.removeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onHtcWeatherUpdated(place: HtcPlaceOption, weather: HtcWeatherInfo?) {
        currentPlace = place
        currentWeather = weather
        currentScene = weather?.let { weatherSceneFor(it.code, it.isDay) } ?: HtcWeatherScene.SUNNY_DAY
        ensureWeatherBitmap()
        invalidate()
    }

    override fun onHtcAppearanceChanged() {
        invalidate()
    }

    override fun onHtcUnlockFlipRequested() {
        val now = LocalDateTime.now()
        val prevMinute = (now.minute + 59) % 60
        dateText = now.format(dateFormatter)
        val hh = "%02d".format(now.hour)
        val mm = "%02d".format(now.minute)
        if (hh != hourState.currentText) {
            hourState.flipTo(hh) { invalidate() }
        }
        minuteState.flipTo(newText = mm, fromText = "%02d".format(prevMinute)) { invalidate() }
    }

    private fun syncTime(animate: Boolean) {
        val now = LocalDateTime.now()
        val hh = "%02d".format(now.hour)
        val mm = "%02d".format(now.minute)
        dateText = now.format(dateFormatter)
        if (animate) {
            if (hh != hourState.currentText) {
                hourState.flipTo(hh) { invalidate() }
            }
            if (mm != minuteState.currentText) {
                minuteState.flipTo(mm) { invalidate() }
            }
        } else {
            hourState.setImmediate(hh)
            minuteState.setImmediate(mm)
        }
        invalidate()
    }

    private fun ensureWeatherBitmap() {
        if (cachedHeroScene == currentScene && weatherHeroBitmap != null && !weatherHeroBitmap!!.isRecycled) {
            return
        }
        weatherHeroBitmap?.recycle()
        weatherHeroBitmap = HtcArtRenderer.renderWeatherArt(currentScene, 240, 162)
        cachedHeroScene = currentScene
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        // 1. Optional frosted translucent widget backing (0% solid -> 100% fully transparent)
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

        val padH = (w * 0.04f).coerceIn(6f * density, 16f * density)
        val padTop = (h * 0.03f).coerceIn(4f * density, 12f * density)
        val infoBarH = (h * 0.25f).coerceIn(42f * density, 68f * density)
        val clockAvailH = (h - padTop - infoBarH).coerceAtLeast(h * 0.56f)
        val clockAvailW = (w - padH * 2f).coerceAtLeast(w * 0.6f)

        val pair = HtcArtRenderer.computeClockPairBounds(padH, padTop, clockAvailW, clockAvailH)
        clockHitRect.set(pair.leftCard.left, pair.leftCard.top, pair.rightCard.right, pair.rightCard.bottom)

        // 2. Draw left (HH) and right (mm) mechanical 3D split-flap cards
        drawFlipCard(canvas, hourState, pair.leftCard)
        drawFlipCard(canvas, minuteState, pair.rightCard)

        // 3. Draw overlapping 3D weather illustration straddling lower center
        val heroW = (pair.pairWidth * 0.42f).coerceAtLeast(64f * density)
        val heroH = heroW * (162f / 240f)
        val heroCx = (pair.leftCard.right + pair.rightCard.left) * 0.5f
        val heroTop = pair.leftCard.bottom - heroH * 0.46f
        weatherRect.set(heroCx - heroW * 0.5f, heroTop, heroCx + heroW * 0.5f, heroTop + heroH)
        weatherHeroBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            canvas.drawBitmap(bmp, null, weatherRect, bitmapPaint)
        }

        // 4. Lower info bar (Left: place + date, Right: temp + weather summary)
        val infoTop = (pair.leftCard.bottom + 2f * density).coerceAtMost(h - infoBarH)
        val infoBottom = h - (6f * density).coerceAtMost(h * 0.04f)
        val textLeft = padH + 4f * density
        val textRight = w - padH - 4f * density
        val lineMidY = infoTop + (infoBottom - infoTop) * 0.46f
        val lineBotY = infoTop + (infoBottom - infoTop) * 0.86f

        val placeSize = (infoBarH * 0.34f).coerceIn(12f * density, 19f * density)
        val subSize = (infoBarH * 0.25f).coerceIn(10f * density, 13.5f * density)
        val tempSize = (infoBarH * 0.48f).coerceIn(16f * density, 26f * density)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textPaint.textSize = placeSize
        textPaint.color = Color.WHITE
        canvas.drawText(currentPlace.label, textLeft, lineMidY, textPaint)

        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = subSize
        textPaint.color = Color.argb(232, 238, 244, 252)
        canvas.drawText(dateText, textLeft, lineBotY, textPaint)

        val tempText = currentWeather?.let { "${it.temp.roundToInt()}°" } ?: "--°"
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textPaint.textSize = tempSize
        textPaint.color = Color.WHITE
        canvas.drawText(tempText, textRight, lineMidY + 2f * density, textPaint)

        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = subSize
        textPaint.color = Color.argb(232, 238, 244, 252)
        canvas.drawText(weatherSummarySubline(currentWeather), textRight, lineBotY, textPaint)
    }

    private fun drawFlipCard(canvas: Canvas, state: FlapDigitState, bounds: HtcArtRenderer.CardBounds) {
        val midY = bounds.centerY
        val topRect = RectF(bounds.left, bounds.top, bounds.right, midY)
        val botRect = RectF(bounds.left, midY, bounds.right, bounds.bottom)
        val p = state.flipProgress

        if (p >= 1f || state.prevTop == null || state.prevBot == null) {
            canvas.drawBitmap(state.curTop, halfSrcRect, topRect, bitmapPaint)
            canvas.drawBitmap(state.curBot, halfSrcRect, botRect, bitmapPaint)
            return
        }

        // Static background halves: new top half revealed behind falling flap + old bottom half
        canvas.drawBitmap(state.curTop, halfSrcRect, topRect, bitmapPaint)
        canvas.drawBitmap(state.prevBot!!, halfSrcRect, botRect, bitmapPaint)

        // Subtle shadow cast onto bottom half as the upper flap folds down
        if (p < 0.5f) {
            val shadowAlpha = ((p / 0.5f) * 95f).roundToInt().coerceIn(0, 110)
            shadePaint.color = Color.argb(shadowAlpha, 0, 0, 0)
            canvas.drawRect(botRect, shadePaint)
        }

        // Moving 3D flap pivoting around the horizontal center hinge (midY)
        val cx = bounds.centerX
        val halfH = bounds.height * 0.5f
        val halfW = bounds.width * 0.5f

        canvas.save()
        camera.save()
        camera.setLocation(0f, 0f, -14f)
        if (p < 0.5f) {
            val angleDeg = -(p / 0.5f) * 90f
            camera.rotateX(angleDeg)
            camera.getMatrix(flipMatrix)
            camera.restore()
            flipMatrix.preTranslate(-cx, -midY)
            flipMatrix.postTranslate(cx, midY)
            canvas.concat(flipMatrix)

            halfDstRect.set(cx - halfW, midY - halfH, cx + halfW, midY)
            canvas.drawBitmap(state.prevTop!!, halfSrcRect, halfDstRect, bitmapPaint)

            val foldDarken = ((p / 0.5f) * 85f).roundToInt().coerceIn(0, 95)
            shadePaint.color = Color.argb(foldDarken, 10, 14, 20)
            canvas.drawRect(halfDstRect, shadePaint)
        } else {
            val u = (p - 0.5f) / 0.5f
            val angleDeg = (1f - u) * 90f
            camera.rotateX(angleDeg)
            camera.getMatrix(flipMatrix)
            camera.restore()
            flipMatrix.preTranslate(-cx, -midY)
            flipMatrix.postTranslate(cx, midY)
            canvas.concat(flipMatrix)

            halfDstRect.set(cx - halfW, midY, cx + halfW, midY + halfH)
            canvas.drawBitmap(state.curBot, halfSrcRect, halfDstRect, bitmapPaint)

            val highlight = ((1f - u) * 55f).roundToInt().coerceIn(0, 65)
            shadePaint.color = Color.argb(highlight, 255, 255, 255)
            canvas.drawRect(halfDstRect, shadePaint)
        }
        canvas.restore()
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
                    handleTap(event.x, event.y)
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                movedBeyondSlop = true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleTap(x: Float, y: Float) {
        val tappedWeather = weatherRect.contains(x, y) || y > clockHitRect.bottom - 10f * density
        if (tappedWeather) {
            HtcWeatherRepository.refreshNow(context, force = true)
            if (HtcWeatherRepository.isTapEffectEnabled()) {
                val launcher = runCatching { NeoLauncher.getLauncher(context) }.getOrNull()
                launcher?.playHtcWeatherEffect(currentScene)
            }
            return
        }
        if (clockHitRect.contains(x, y)) {
            openSystemClockApp()
        }
    }

    private fun openSystemClockApp() {
        val candidates = listOf(
            Intent(AlarmClock.ACTION_SHOW_ALARMS),
            Intent(AlarmClock.ACTION_SET_ALARM),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return
            }
        }
    }

    companion object {
        private const val FLIP_DURATION_MS = 460L
    }
}
