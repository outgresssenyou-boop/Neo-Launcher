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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import com.android.launcher3.LauncherState
import com.android.launcher3.views.BaseDragLayer
import com.neoapps.neolauncher.NeoLauncher
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Native fullscreen translucent weather animation overlay rendered directly on
 * [NeoLauncher.getDragLayer] with zero Activity transition flicker.
 *
 * Touch events pass straight through so home-screen icons and gestures stay
 * immediately interactive while the weather scene plays across the display.
 */
@SuppressLint("ViewConstructor")
class HtcWeatherEffectOverlayView(
    private val launcher: NeoLauncher,
    private var scene: HtcWeatherScene,
) : View(launcher) {

    private data class RainDropParticle(
        val xFrac: Float,
        val yFrac: Float,
        val radiusDp: Float,
        val appearAt: Float,
        val dripSpeed: Float,
    )

    private data class RainStreak(
        val xFrac: Float,
        val yOffset: Float,
        val speed: Float,
        val lengthDp: Float,
        val alpha: Float,
    )

    private data class SnowParticle(
        val xFrac: Float,
        val yStart: Float,
        val speedY: Float,
        val swayAmp: Float,
        val swayFreq: Float,
        val phase: Float,
        val radiusDp: Float,
        val isCrystal: Boolean,
        val alpha: Float,
    )

    private data class CloudDrift(
        val startX: Float,
        val speedX: Float,
        val yFrac: Float,
        val widthFrac: Float,
        val heightFrac: Float,
        val alpha: Float,
        val dark: Boolean,
    )

    private data class StarDot(
        val xFrac: Float,
        val yFrac: Float,
        val radiusDp: Float,
        val phase: Float,
        val freq: Float,
    )

    private data class LightningSegment(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val widthRatio: Float,
    )

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tempRect = RectF()
    private val tempPath = Path()
    private val moonOuterPath = Path()
    private val moonCutoutPath = Path()

    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var isDismissing = false

    private val rainDrops: List<RainDropParticle> by lazy {
        val rng = Random(42)
        List(46) {
            RainDropParticle(
                xFrac = 0.06f + rng.nextFloat() * 0.88f,
                yFrac = 0.08f + rng.nextFloat() * 0.78f,
                radiusDp = 4.5f + rng.nextFloat() * 9.5f,
                appearAt = rng.nextFloat() * 0.30f,
                dripSpeed = if (rng.nextFloat() < 0.35f) 0.05f + rng.nextFloat() * 0.09f else 0f,
            )
        }
    }

    private val rainStreaks: List<RainStreak> by lazy {
        val rng = Random(108)
        List(58) {
            RainStreak(
                xFrac = rng.nextFloat(),
                yOffset = rng.nextFloat(),
                speed = 2.6f + rng.nextFloat() * 2.4f,
                lengthDp = 24f + rng.nextFloat() * 34f,
                alpha = 0.22f + rng.nextFloat() * 0.35f,
            )
        }
    }

    private val snowParticles: List<SnowParticle> by lazy {
        val rng = Random(77)
        List(70) { idx ->
            SnowParticle(
                xFrac = rng.nextFloat(),
                yStart = -0.15f + rng.nextFloat() * 1.15f,
                speedY = 0.35f + rng.nextFloat() * 0.55f,
                swayAmp = 0.015f + rng.nextFloat() * 0.035f,
                swayFreq = 1.8f + rng.nextFloat() * 2.4f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                radiusDp = 2.2f + rng.nextFloat() * 6.5f,
                isCrystal = idx % 5 == 0,
                alpha = 0.45f + rng.nextFloat() * 0.50f,
            )
        }
    }

    private val lightClouds: List<CloudDrift> by lazy { buildClouds(stormy = false) }
    private val stormyClouds: List<CloudDrift> by lazy { buildClouds(stormy = true) }

    private fun currentClouds(): List<CloudDrift> =
        if (scene == HtcWeatherScene.THUNDERSTORM || scene == HtcWeatherScene.RAIN) {
            stormyClouds
        } else {
            lightClouds
        }

    private fun buildClouds(stormy: Boolean): List<CloudDrift> = listOf(
        CloudDrift(-0.35f, 0.55f, 0.14f, 0.72f, 0.17f, if (stormy) 0.78f else 0.62f, stormy),
        CloudDrift(0.28f, 0.42f, 0.22f, 0.80f, 0.19f, if (stormy) 0.84f else 0.68f, stormy),
        CloudDrift(-0.15f, 0.68f, 0.33f, 0.66f, 0.16f, if (stormy) 0.72f else 0.54f, stormy),
        CloudDrift(0.55f, -0.38f, 0.18f, 0.70f, 0.16f, if (stormy) 0.68f else 0.52f, stormy),
        CloudDrift(-0.45f, 0.82f, 0.44f, 0.58f, 0.14f, if (stormy) 0.55f else 0.42f, stormy),
    )

    private val stars: List<StarDot> by lazy {
        val rng = Random(303)
        List(50) {
            StarDot(
                xFrac = 0.04f + rng.nextFloat() * 0.92f,
                yFrac = 0.04f + rng.nextFloat() * 0.58f,
                radiusDp = 1.1f + rng.nextFloat() * 2.4f,
                phase = rng.nextFloat() * 6.28f,
                freq = 3.0f + rng.nextFloat() * 5.0f,
            )
        }
    }

    private val boltsA: List<LightningSegment> by lazy { buildLightningBolt(seed = 11, startX = 0.62f) }
    private val boltsB: List<LightningSegment> by lazy { buildLightningBolt(seed = 29, startX = 0.34f) }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        elevation = 48f * density
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    fun restartWithScene(newScene: HtcWeatherScene) {
        scene = newScene
        isDismissing = false
        startAnimation()
    }

    private fun cancelAnimatorSafely() {
        val existing = animator ?: return
        animator = null
        existing.removeAllUpdateListeners()
        existing.removeAllListeners()
        existing.cancel()
    }

    fun startAnimation() {
        cancelAnimatorSafely()
        isDismissing = false
        progress = 0f
        val durationMs = when (scene) {
            HtcWeatherScene.RAIN -> 4400L
            HtcWeatherScene.THUNDERSTORM -> 4200L
            else -> 3800L
        }
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { valueAnimator ->
                if (isDismissing) return@addUpdateListener
                progress = valueAnimator.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation && !isDismissing) {
                        post { dismissNow() }
                    }
                }
            })
        }
        animator = anim
        anim.start()
        invalidate()
    }

    fun dismissNow() {
        if (isDismissing) return
        isDismissing = true
        cancelAnimatorSafely()
        removeSelf()
    }

    override fun onDetachedFromWindow() {
        isDismissing = true
        cancelAnimatorSafely()
        super.onDetachedFromWindow()
    }

    private fun removeSelf() {
        val parentGroup = parent as? ViewGroup ?: return
        parentGroup.removeView(this)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = progress.coerceIn(0f, 1f)
        val masterAlpha = when {
            t < 0.08f -> t / 0.08f
            t > 0.84f -> ((1f - t) / 0.16f).coerceIn(0f, 1f)
            else -> 1f
        }
        try {
            when (scene) {
                HtcWeatherScene.SUNNY_DAY -> drawSunnyEffect(canvas, w, h, t, masterAlpha)
                HtcWeatherScene.PARTLY_CLOUDY -> {
                    drawSunnyEffect(canvas, w, h, t, masterAlpha * 0.75f)
                    drawDriftingClouds(canvas, w, h, currentClouds().take(3), t, masterAlpha * 0.92f)
                }
                HtcWeatherScene.CLOUDY -> drawDriftingClouds(canvas, w, h, currentClouds(), t, masterAlpha)
                HtcWeatherScene.RAIN -> drawRainAndWiperEffect(canvas, w, h, t, masterAlpha)
                HtcWeatherScene.THUNDERSTORM -> drawThunderstormEffect(canvas, w, h, t, masterAlpha)
                HtcWeatherScene.SNOW -> drawSnowEffect(canvas, w, h, t, masterAlpha)
                HtcWeatherScene.CLEAR_NIGHT -> drawNightEffect(canvas, w, h, t, masterAlpha)
            }
        } catch (_: Throwable) {
            // Never crash the launcher if a transient canvas/shader error occurs during animation
        } finally {
            fillPaint.shader = null
            strokePaint.shader = null
        }
    }

    private fun drawSunnyEffect(canvas: Canvas, w: Float, h: Float, t: Float, alpha: Float) {
        val sunX = w * (0.88f - t * 0.06f)
        val sunY = h * (0.11f + t * 0.02f)
        val maxR = hypot(w, h).coerceAtLeast(1f)
        val glowR = (maxR * 0.58f).coerceAtLeast(1f)

        fillPaint.shader = RadialGradient(
            sunX,
            sunY,
            glowR,
            intArrayOf(
                argb(0.78f * alpha, 255, 246, 200),
                argb(0.38f * alpha, 255, 201, 77),
                argb(0.10f * alpha, 255, 152, 0),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.36f, 0.70f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(sunX, sunY, glowR, fillPaint)
        fillPaint.shader = null

        val rayCount = 9
        for (i in 0 until rayCount) {
            val baseAngle = (115f + i * 16f + t * 14f) * (PI.toFloat() / 180f)
            val spread = (4.5f + (i % 3) * 2.2f) * (PI.toFloat() / 180f)
            val rayLen = (maxR * (0.55f + (i % 2) * 0.25f)).coerceAtLeast(1f)
            tempPath.reset()
            tempPath.moveTo(sunX, sunY)
            tempPath.lineTo(sunX + cos(baseAngle - spread) * rayLen, sunY + sin(baseAngle - spread) * rayLen)
            tempPath.lineTo(sunX + cos(baseAngle + spread) * rayLen, sunY + sin(baseAngle + spread) * rayLen)
            tempPath.close()

            val shimmer = 0.65f + 0.35f * sin(t * 7f + i * 1.1f)
            fillPaint.shader = RadialGradient(
                sunX,
                sunY,
                rayLen,
                intArrayOf(argb(0.22f * alpha * shimmer, 255, 252, 224), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(tempPath, fillPaint)
            fillPaint.shader = null
        }

        val axisX = w * 0.45f - sunX
        val axisY = h * 0.52f - sunY
        val flares = listOf(
            Triple(0.38f, 32f, Color.rgb(255, 229, 127)),
            Triple(0.65f, 18f, Color.rgb(128, 222, 234)),
            Triple(0.95f, 54f, Color.rgb(255, 204, 128)),
            Triple(1.22f, 22f, Color.rgb(179, 157, 219)),
            Triple(1.48f, 70f, Color.rgb(255, 245, 157)),
        )
        for ((pos, rDp, tint) in flares) {
            val scale = pos + sin(t * 3.14f) * 0.05f
            val cx = sunX + axisX * scale
            val cy = sunY + axisY * scale
            val r = (rDp * density).coerceAtLeast(1f)
            fillPaint.shader = RadialGradient(
                cx,
                cy,
                r,
                intArrayOf(
                    withAlpha(tint, 0.26f * alpha),
                    withAlpha(tint, 0.08f * alpha),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, r, fillPaint)
            fillPaint.shader = null

            strokePaint.color = withAlpha(tint, 0.24f * alpha)
            strokePaint.strokeWidth = 1.5f * density
            canvas.drawCircle(cx, cy, r * 0.86f, strokePaint)
        }
    }

    private fun drawDriftingClouds(
        canvas: Canvas,
        w: Float,
        h: Float,
        list: List<CloudDrift>,
        t: Float,
        alpha: Float,
    ) {
        val puffs = listOf(
            Triple(-0.28f, 0.12f, 0.24f),
            Triple(-0.10f, -0.10f, 0.32f),
            Triple(0.14f, -0.06f, 0.29f),
            Triple(0.30f, 0.12f, 0.22f),
            Triple(0.02f, 0.14f, 0.28f),
        )
        for (c in list) {
            val cx = w * (c.startX + c.speedX * t + 0.5f)
            val cy = h * c.yFrac
            val cw = w * c.widthFrac
            val ch = h * c.heightFrac
            val a = c.alpha * alpha
            val topColor = if (c.dark) argb(a, 96, 110, 128) else argb(a, 255, 255, 255)
            val botColor = if (c.dark) argb(a * 0.9f, 43, 53, 68) else argb(a * 0.85f, 184, 201, 220)
            fillPaint.shader = LinearGradient(
                0f,
                cy - ch * 0.6f,
                0f,
                cy + ch * 0.5f,
                topColor,
                botColor,
                Shader.TileMode.CLAMP,
            )
            for ((px, py, pr) in puffs) {
                tempRect.set(
                    cx + cw * (px - pr),
                    cy + ch * (py - pr * 1.15f),
                    cx + cw * (px + pr),
                    cy + ch * (py + pr * 0.95f),
                )
                canvas.drawOval(tempRect, fillPaint)
            }
            fillPaint.shader = null
        }
    }

    private fun drawRainAndWiperEffect(canvas: Canvas, w: Float, h: Float, t: Float, alpha: Float) {
        fillPaint.color = argb(0.24f * alpha, 14, 29, 45)
        canvas.drawRect(0f, 0f, w, h, fillPaint)

        drawRainStreaks(canvas, w, h, t, alpha * 0.75f)

        val pivotX = w * 0.50f
        val pivotY = h * 1.06f
        val wiperRadius = hypot(w * 0.65f, h * 0.96f)
        val sweep1Start = 0.34f
        val sweep1End = 0.62f
        val sweep2End = 0.84f

        val wiperAngleDeg: Float? = when {
            t < sweep1Start -> null
            t <= sweep1End -> -20f - 140f * easeInOut((t - sweep1Start) / (sweep1End - sweep1Start))
            t <= sweep2End -> -160f + 142f * easeInOut((t - sweep1End) / (sweep2End - sweep1End))
            else -> null
        }
        val maxClearedLeftDeg = when {
            t < sweep1Start -> -20f
            t <= sweep1End -> -20f - 140f * easeInOut((t - sweep1Start) / (sweep1End - sweep1Start))
            else -> -160f
        }

        for (d in rainDrops) {
            if (t < d.appearAt) continue
            val age = t - d.appearAt
            val dx = w * d.xFrac
            val dy = h * (d.yFrac + d.dripSpeed * age).coerceAtMost(0.96f)
            val dist = hypot(dx - pivotX, dy - pivotY)
            val angleDeg = (atan2(dy - pivotY, dx - pivotX) * (180.0 / PI)).toFloat()
            if (HtcArtRenderer.isDropletWiped(dist, wiperRadius, angleDeg, maxClearedLeftDeg)) {
                continue
            }

            val popIn = ((t - d.appearAt) / 0.08f).coerceIn(0f, 1f)
            val r = (d.radiusDp * density * (0.7f + 0.3f * popIn)).coerceAtLeast(1f)
            val dropAlpha = alpha * popIn

            fillPaint.color = argb(0.28f * dropAlpha, 0, 0, 0)
            tempRect.set(dx - r * 0.85f, dy - r * 0.65f + 2f * density, dx + r * 0.85f, dy + r * 1.35f + 2f * density)
            canvas.drawOval(tempRect, fillPaint)

            fillPaint.shader = RadialGradient(
                dx,
                dy + r * 0.35f,
                (r * 1.15f).coerceAtLeast(1f),
                intArrayOf(
                    argb(0.30f * dropAlpha, 221, 244, 255),
                    argb(0.48f * dropAlpha, 124, 200, 248),
                    argb(0.70f * dropAlpha, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            tempRect.set(dx - r * 0.85f, dy - r * 0.95f, dx + r * 0.85f, dy + r * 1.00f)
            canvas.drawOval(tempRect, fillPaint)
            fillPaint.shader = null

            strokePaint.color = argb(0.50f * dropAlpha, 255, 255, 255)
            strokePaint.strokeWidth = 1f * density
            canvas.drawOval(tempRect, strokePaint)

            fillPaint.color = argb(0.88f * dropAlpha, 255, 255, 255)
            canvas.drawCircle(dx - r * 0.28f, dy - r * 0.36f, r * 0.26f, fillPaint)
        }

        if (wiperAngleDeg != null) {
            val rad = wiperAngleDeg * (PI.toFloat() / 180f)
            val startX = pivotX + cos(rad) * (wiperRadius * 0.26f)
            val startY = pivotY + sin(rad) * (wiperRadius * 0.26f)
            val endX = pivotX + cos(rad) * (wiperRadius * 0.96f)
            val endY = pivotY + sin(rad) * (wiperRadius * 0.96f)

            val trailAngle = (wiperAngleDeg + if (t <= sweep1End) 6f else -6f) * (PI.toFloat() / 180f)
            val trailEndX = pivotX + cos(trailAngle) * (wiperRadius * 0.96f)
            val trailEndY = pivotY + sin(trailAngle) * (wiperRadius * 0.96f)
            tempPath.reset()
            tempPath.moveTo(startX, startY)
            tempPath.lineTo(endX, endY)
            tempPath.lineTo(trailEndX, trailEndY)
            tempPath.close()
            fillPaint.color = argb(0.14f * alpha, 179, 229, 252)
            canvas.drawPath(tempPath, fillPaint)

            strokePaint.color = argb(0.55f * alpha, 0, 0, 0)
            strokePaint.strokeWidth = 8f * density
            canvas.drawLine(pivotX + 3f * density, pivotY + 3f * density, endX + 3f * density, endY + 3f * density, strokePaint)

            strokePaint.color = argb(0.95f * alpha, 38, 50, 56)
            strokePaint.strokeWidth = 7f * density
            canvas.drawLine(pivotX, pivotY, endX, endY, strokePaint)

            strokePaint.color = argb(0.98f * alpha, 16, 20, 24)
            strokePaint.strokeWidth = 10f * density
            canvas.drawLine(startX, startY, endX, endY, strokePaint)

            strokePaint.color = argb(0.72f * alpha, 207, 216, 220)
            strokePaint.strokeWidth = 2.2f * density
            canvas.drawLine(startX, startY, endX, endY, strokePaint)
        }
    }

    private fun drawRainStreaks(canvas: Canvas, w: Float, h: Float, t: Float, alpha: Float) {
        strokePaint.strokeWidth = 1.4f * density
        for (s in rainStreaks) {
            val yFrac = ((s.yOffset + t * s.speed) % 1.25f) - 0.15f
            val x = w * ((s.xFrac - yFrac * 0.14f + 1f) % 1f)
            val y = h * yFrac
            val len = s.lengthDp * density
            strokePaint.color = argb(s.alpha * alpha, 204, 236, 255)
            canvas.drawLine(x, y, x - len * 0.18f, y + len, strokePaint)
        }
    }

    private fun drawThunderstormEffect(canvas: Canvas, w: Float, h: Float, t: Float, alpha: Float) {
        fillPaint.color = argb(0.36f * alpha, 10, 17, 29)
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        drawDriftingClouds(canvas, w, h, currentClouds().take(3), t, alpha)
        drawRainStreaks(canvas, w, h, t, alpha * 0.95f)

        val flashA = lightningPulse(t, 0.24f)
        val flashB = lightningPulse(t, 0.58f)
        val flashIntensity = maxOf(flashA, flashB)
        if (flashIntensity > 0.01f) {
            fillPaint.color = argb(0.42f * flashIntensity * alpha, 234, 246, 255)
            canvas.drawRect(0f, 0f, w, h, fillPaint)
        }
        if (flashA > 0.01f) drawLightningSegments(canvas, w, h, boltsA, flashA * alpha)
        if (flashB > 0.01f) drawLightningSegments(canvas, w, h, boltsB, flashB * alpha)
    }

    private fun drawLightningSegments(
        canvas: Canvas,
        w: Float,
        h: Float,
        segments: List<LightningSegment>,
        intensity: Float,
    ) {
        for (seg in segments) {
            val x1 = w * seg.x1
            val y1 = h * seg.y1
            val x2 = w * seg.x2
            val y2 = h * seg.y2
            strokePaint.color = argb(0.52f * intensity, 130, 177, 255)
            strokePaint.strokeWidth = 11f * seg.widthRatio * density
            canvas.drawLine(x1, y1, x2, y2, strokePaint)

            strokePaint.color = argb(0.96f * intensity, 255, 255, 255)
            strokePaint.strokeWidth = 3.2f * seg.widthRatio * density
            canvas.drawLine(x1, y1, x2, y2, strokePaint)
        }
    }

    private fun drawSnowEffect(canvas: Canvas, w: Float, h: Float, t: Float, alpha: Float) {
        fillPaint.shader = LinearGradient(
            0f,
            h * 0.65f,
            0f,
            h,
            Color.TRANSPARENT,
            argb(0.18f * alpha, 214, 238, 255),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, h * 0.65f, w, h, fillPaint)
        fillPaint.shader = null

        for (p in snowParticles) {
            val yFrac = ((p.yStart + t * p.speedY + 1.2f) % 1.2f) - 0.1f
            val xFrac = p.xFrac + sin(t * p.swayFreq * PI.toFloat() + p.phase) * p.swayAmp
            val cx = w * xFrac
            val cy = h * yFrac
            val r = (p.radiusDp * density).coerceAtLeast(1f)
            val a = p.alpha * alpha

            if (p.isCrystal) {
                fillPaint.color = argb(0.25f * a, 179, 229, 252)
                canvas.drawCircle(cx, cy, r * 1.3f, fillPaint)
                strokePaint.color = argb(a, 255, 255, 255)
                strokePaint.strokeWidth = 1.6f * density
                for (k in 0 until 3) {
                    val ang = (k * 60f + t * 50f) * (PI.toFloat() / 180f)
                    val dx = cos(ang) * r
                    val dy = sin(ang) * r
                    canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, strokePaint)
                }
            } else {
                fillPaint.shader = RadialGradient(
                    cx,
                    cy,
                    r,
                    intArrayOf(argb(a, 255, 255, 255), argb(0.25f * a, 255, 255, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(cx, cy, r, fillPaint)
                fillPaint.shader = null
            }
        }
    }

    private fun drawNightEffect(canvas: Canvas, w: Float, h: Float, t: Float, alpha: Float) {
        fillPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h * 0.72f,
            intArrayOf(argb(0.56f * alpha, 10, 20, 43), argb(0.24f * alpha, 16, 34, 68), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h * 0.72f, fillPaint)
        fillPaint.shader = null

        for (s in stars) {
            val twinkle = 0.35f + 0.65f * ((sin(t * s.freq * PI.toFloat() + s.phase) + 1f) * 0.5f)
            fillPaint.color = argb(twinkle * alpha, 255, 252, 226)
            canvas.drawCircle(w * s.xFrac, h * s.yFrac, s.radiusDp * density, fillPaint)
        }

        val moonX = w * 0.78f
        val moonY = h * 0.16f
        val moonR = (30f * density).coerceAtLeast(1f)
        fillPaint.shader = RadialGradient(
            moonX,
            moonY,
            (moonR * 3.2f).coerceAtLeast(1f),
            intArrayOf(argb(0.42f * alpha, 214, 233, 255), argb(0.14f * alpha, 127, 174, 235), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(moonX, moonY, moonR * 3.2f, fillPaint)
        fillPaint.shader = null

        moonOuterPath.reset()
        moonOuterPath.addCircle(moonX, moonY, moonR, Path.Direction.CW)
        moonCutoutPath.reset()
        moonCutoutPath.addCircle(moonX + moonR * 0.38f, moonY - moonR * 0.20f, moonR * 0.84f, Path.Direction.CW)
        moonOuterPath.op(moonCutoutPath, Path.Op.DIFFERENCE)
        fillPaint.color = argb(0.94f * alpha, 255, 248, 214)
        canvas.drawPath(moonOuterPath, fillPaint)

        drawShootingStar(canvas, w, h, t, 0.18f, 0.48f, 0.84f, 0.08f, 0.22f, 0.32f, alpha)
        drawShootingStar(canvas, w, h, t, 0.52f, 0.80f, 0.62f, 0.12f, 0.14f, 0.38f, alpha)
    }

    private fun drawShootingStar(
        canvas: Canvas,
        w: Float,
        h: Float,
        t: Float,
        startT: Float,
        endT: Float,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        alpha: Float,
    ) {
        if (t < startT || t > endT) return
        val u = ((t - startT) / (endT - startT)).coerceIn(0f, 1f)
        val tailU = (u - 0.22f).coerceAtLeast(0f)
        val headX = w * (fromX + (toX - fromX) * u)
        val headY = h * (fromY + (toY - fromY) * u)
        val tailX = w * (fromX + (toX - fromX) * tailU)
        val tailY = h * (fromY + (toY - fromY) * tailU)
        if (hypot(headX - tailX, headY - tailY) < 1f) return
        val fade = sin(u * PI.toFloat()).coerceIn(0f, 1f) * alpha

        strokePaint.shader = LinearGradient(
            tailX,
            tailY,
            headX,
            headY,
            Color.TRANSPARENT,
            argb(0.95f * fade, 255, 255, 255),
            Shader.TileMode.CLAMP,
        )
        strokePaint.strokeWidth = 2.6f * density
        canvas.drawLine(tailX, tailY, headX, headY, strokePaint)
        strokePaint.shader = null

        fillPaint.color = argb(fade, 255, 255, 255)
        canvas.drawCircle(headX, headY, 3.2f * density, fillPaint)
    }

    private fun buildLightningBolt(seed: Int, startX: Float): List<LightningSegment> {
        val rng = Random(seed)
        val out = mutableListOf<LightningSegment>()
        var cx = startX
        var cy = 0.04f
        for (i in 0 until 11) {
            val nx = (cx + (rng.nextFloat() - 0.5f) * 0.11f).coerceIn(0.12f, 0.88f)
            val ny = cy + 0.055f + rng.nextFloat() * 0.025f
            out += LightningSegment(cx, cy, nx, ny, 1f - i * 0.05f)
            if (i in 2..7 && rng.nextFloat() < 0.55f) {
                var bx = nx
                var by = ny
                val dir = if (rng.nextBoolean()) 1f else -1f
                for (b in 0 until 3) {
                    val bnx = (bx + dir * (0.04f + rng.nextFloat() * 0.05f)).coerceIn(0.05f, 0.95f)
                    val bny = by + 0.045f + rng.nextFloat() * 0.025f
                    out += LightningSegment(bx, by, bnx, bny, 0.45f - b * 0.1f)
                    bx = bnx
                    by = bny
                }
            }
            cx = nx
            cy = ny
        }
        return out
    }

    private fun lightningPulse(t: Float, center: Float): Float {
        val d1 = abs(t - center)
        val d2 = abs(t - (center + 0.06f))
        val p1 = (1f - d1 / 0.045f).coerceIn(0f, 1f).pow(1.6f)
        val p2 = (1f - d2 / 0.035f).coerceIn(0f, 1f).pow(1.8f) * 0.78f
        return maxOf(p1, p2)
    }

    private fun easeInOut(u: Float): Float {
        val c = u.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun argb(alphaFrac: Float, r: Int, g: Int, b: Int): Int =
        Color.argb((alphaFrac.coerceIn(0f, 1f) * 255f).roundToInt(), r, g, b)

    private fun withAlpha(color: Int, alphaFrac: Float): Int =
        Color.argb((alphaFrac.coerceIn(0f, 1f) * 255f).roundToInt(), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        @JvmStatic
        fun show(launcher: NeoLauncher, scene: HtcWeatherScene? = null, force: Boolean = false) {
            if (launcher.isFinishing || launcher.isDestroyed) return
            if (!force && !launcher.isInState(LauncherState.NORMAL)) return
            val dragLayer = launcher.dragLayer ?: return
            if (!dragLayer.isAttachedToWindow) return

            val resolvedScene = scene ?: HtcWeatherRepository.currentScene(launcher)
            var reusableOverlay: HtcWeatherEffectOverlayView? = null
            for (i in dragLayer.childCount - 1 downTo 0) {
                val child = dragLayer.getChildAt(i)
                if (child is HtcWeatherEffectOverlayView) {
                    if (reusableOverlay == null && !child.isDismissing) {
                        reusableOverlay = child
                    } else {
                        child.dismissNow()
                    }
                }
            }

            if (reusableOverlay != null) {
                reusableOverlay.bringToFront()
                reusableOverlay.restartWithScene(resolvedScene)
                return
            }

            val overlay = HtcWeatherEffectOverlayView(launcher, resolvedScene)
            val lp = BaseDragLayer.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            dragLayer.addView(overlay, lp)
            overlay.startAnimation()
        }
    }
}
