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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.cos
import kotlin.math.sin

/**
 * Original procedural Canvas renderer for Neo Launcher's HTC Sense-inspired
 * bright white mechanical split-flap clock cards and 3D-styled weather art.
 *
 * All visuals are synthesized procedurally at runtime with zero third-party assets.
 */
object HtcArtRenderer {

    internal const val CARD_W = 220
    internal const val CARD_H = 256
    internal const val PAIR_GAP_PX = 14
    internal const val PAIR_W = CARD_W * 2 + PAIR_GAP_PX
    internal const val PAIR_H = CARD_H

    data class CardBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    data class ClockPairBounds(
        val leftCard: CardBounds,
        val rightCard: CardBounds,
    ) {
        val pairWidth: Float get() = rightCard.right - leftCard.left
        val cardHeight: Float get() = leftCard.height
    }

    data class ClockShellLayout(
        val shell: CardBounds,
        val leftCard: CardBounds,
        val rightCard: CardBounds,
        val infoTop: Float,
        val infoBottom: Float,
        val padH: Float,
    ) {
        val pairWidth: Float get() = rightCard.right - leftCard.left
    }

    /**
     * Computes a golden-ratio widget shell centered inside [w] × [h] so the
     * translucent backdrop, 454:256 flip-card pair, overlapping 3D weather art,
     * and lower info bar always stay tightly proportioned regardless of tall
     * (4×4/4×5) or wide (5×2) widget spans.
     */
    internal fun computeClockShellLayout(
        w: Float,
        h: Float,
        density: Float,
    ): ClockShellLayout {
        val safeW = w.coerceAtLeast(1f)
        val safeH = h.coerceAtLeast(1f)
        val d = density.coerceAtLeast(1f)
        val padH = (safeW * 0.036f).coerceIn(8f * d, 14f * d)
        val padTop = (10f * d).coerceAtMost(safeH * 0.08f)
        val padBottom = (8f * d).coerceAtMost(safeH * 0.06f)
        val infoBarH = (safeW * 0.16f).coerceIn(44f * d, 62f * d).coerceAtMost(safeH * 0.32f)

        val availClockW = (safeW - padH * 2f).coerceAtLeast(1f)
        val availClockH = (safeH - padTop - padBottom - infoBarH).coerceAtLeast(1f)
        val pair = computeClockPairBounds(0f, 0f, availClockW, availClockH)

        val shellW = (pair.pairWidth + padH * 2f).coerceAtMost(safeW)
        val shellH = (padTop + pair.cardHeight + infoBarH + padBottom).coerceAtMost(safeH)
        val shellLeft = (safeW - shellW) * 0.5f
        val shellTop = (safeH - shellH) * 0.5f
        val shell = CardBounds(shellLeft, shellTop, shellLeft + shellW, shellTop + shellH)

        val cardStartX = shellLeft + (shellW - pair.pairWidth) * 0.5f
        val cardTop = shellTop + padTop
        val cardW = pair.leftCard.width
        val cardH = pair.cardHeight
        val gap = pair.rightCard.left - pair.leftCard.right
        val leftCard = CardBounds(cardStartX, cardTop, cardStartX + cardW, cardTop + cardH)
        val rightCard = CardBounds(
            cardStartX + cardW + gap,
            cardTop,
            cardStartX + cardW * 2f + gap,
            cardTop + cardH,
        )
        val infoTop = cardTop + cardH + 2f * d
        val infoBottom = shell.bottom - padBottom
        return ClockShellLayout(
            shell = shell,
            leftCard = leftCard,
            rightCard = rightCard,
            infoTop = infoTop,
            infoBottom = infoBottom,
            padH = padH,
        )
    }

    /**
     * Computes exact portrait-locked (220:256 per card, 14px-proportional gap)
     * left/right flip card rects centered inside [availW] × [availH].
     */
    internal fun computeClockPairBounds(
        left: Float,
        top: Float,
        availW: Float,
        availH: Float,
    ): ClockPairBounds {
        val safeW = availW.coerceAtLeast(1f)
        val safeH = availH.coerceAtLeast(1f)
        val pairAspect = PAIR_W.toFloat() / PAIR_H.toFloat()
        val pairW: Float
        val pairH: Float
        if (safeW / safeH > pairAspect) {
            pairH = safeH
            pairW = pairH * pairAspect
        } else {
            pairW = safeW
            pairH = pairW / pairAspect
        }
        val startX = left + (safeW - pairW) * 0.5f
        val startY = top + (safeH - pairH) * 0.5f
        val cardW = pairW * (CARD_W.toFloat() / PAIR_W.toFloat())
        val gap = pairW * (PAIR_GAP_PX.toFloat() / PAIR_W.toFloat())
        return ClockPairBounds(
            leftCard = CardBounds(startX, startY, startX + cardW, startY + pairH),
            rightCard = CardBounds(startX + cardW + gap, startY, startX + cardW * 2f + gap, startY + pairH),
        )
    }

    /** Pure helper checking whether the windshield wiper arc clears a glass droplet. */
    internal fun isDropletWiped(
        distFromPivot: Float,
        wiperRadius: Float,
        angleDeg: Float,
        maxClearedLeftDeg: Float,
    ): Boolean = distFromPivot <= wiperRadius * 0.98f &&
        angleDeg >= maxClearedLeftDeg &&
        angleDeg <= -18f

    /** Renders a complete bright white stacked split-flap card with digits & seam. */
    fun renderFlipCard(text: String): Bitmap {
        val bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val card = drawCardBody(canvas, 0f, 0f, CARD_W.toFloat(), CARD_H.toFloat())
        val midY = card.centerY()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(22, 24, 28)
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = card.height() * 0.78f
        }
        val fm = paint.fontMetrics
        val baseline = midY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, card.centerX(), baseline, paint)

        drawSeamAndHinges(canvas, 0f, CARD_W.toFloat(), midY)
        return bmp
    }

    /** Renders top or bottom half of a split-flap card for 3D mechanical rotation. */
    fun renderFlipHalf(text: String, topHalf: Boolean): Bitmap {
        val full = renderFlipCard(text)
        val halfH = CARD_H / 2
        val y = if (topHalf) 0 else halfH
        val half = Bitmap.createBitmap(full, 0, y, CARD_W, halfH)
        full.recycle()
        return half
    }

    private fun drawCardBody(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
    ): RectF {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val padX = 5f
        val padTop = 4f
        val padBottom = 14f
        val card = RectF(left + padX, top + padTop, left + width - padX, top + height - padBottom)
        val radius = 20f

        // Soft drop shadow underneath stack
        paint.color = Color.argb(95, 0, 0, 0)
        canvas.drawRoundRect(
            RectF(card.left + 1f, card.top + 8f, card.right - 1f, card.bottom + 10f),
            radius,
            radius,
            paint,
        )

        // Stacked under-flap sheets peeking at the bottom
        paint.color = Color.rgb(214, 218, 224)
        canvas.drawRoundRect(
            RectF(card.left + 3f, card.top + 6f, card.right - 3f, card.bottom + 6f),
            radius,
            radius,
            paint,
        )
        paint.color = Color.rgb(234, 237, 241)
        canvas.drawRoundRect(
            RectF(card.left + 1.5f, card.top + 3f, card.right - 1.5f, card.bottom + 3f),
            radius,
            radius,
            paint,
        )

        // Crisp pure-white split-flap surface with subtle depth contour
        paint.shader = LinearGradient(
            0f,
            card.top,
            0f,
            card.bottom,
            intArrayOf(
                Color.rgb(252, 253, 255),
                Color.rgb(255, 255, 255),
                Color.rgb(245, 247, 250),
                Color.rgb(255, 255, 255),
                Color.rgb(247, 249, 252),
            ),
            floatArrayOf(0f, 0.44f, 0.495f, 0.515f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(card, radius, radius, paint)
        paint.shader = null

        // Inner white bevel sheen
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.argb(230, 255, 255, 255)
        canvas.drawRoundRect(
            RectF(card.left + 1.5f, card.top + 1.5f, card.right - 1.5f, card.bottom - 1.5f),
            radius - 1f,
            radius - 1f,
            paint,
        )

        // Crisp outer hairline border so white cards pop even on bright wallpapers
        paint.strokeWidth = 1.6f
        paint.color = Color.argb(75, 0, 0, 0)
        canvas.drawRoundRect(card, radius, radius, paint)
        paint.style = Paint.Style.FILL
        return card
    }

    private fun drawSeamAndHinges(
        canvas: Canvas,
        left: Float,
        width: Float,
        midY: Float,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cardLeft = left + 5f
        val cardRight = left + width - 5f

        // Center split seam: crisp dark slot + bright lower flap highlight
        paint.color = Color.argb(185, 18, 22, 28)
        canvas.drawRect(cardLeft + 2f, midY - 2f, cardRight - 2f, midY + 1.5f, paint)
        paint.color = Color.argb(210, 255, 255, 255)
        canvas.drawRect(cardLeft + 2f, midY + 1.5f, cardRight - 2f, midY + 3.5f, paint)

        // Metallic left & right hinge tabs
        val notchW = 9f
        val notchH = 26f
        fun drawHinge(hLeft: Float, hRight: Float) {
            val rect = RectF(hLeft, midY - notchH / 2f, hRight, midY + notchH / 2f)
            paint.shader = LinearGradient(
                0f,
                rect.top,
                0f,
                rect.bottom,
                intArrayOf(
                    Color.rgb(65, 70, 78),
                    Color.rgb(165, 172, 182),
                    Color.rgb(55, 60, 68),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, 3.5f, 3.5f, paint)
            paint.shader = null
        }
        drawHinge(cardLeft - 1.5f, cardLeft + notchW)
        drawHinge(cardRight - notchW, cardRight + 1.5f)
    }

    /** Renders procedural 3D-styled weather art into an ARGB_8888 bitmap. */
    fun renderWeatherArt(scene: HtcWeatherScene, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val w = width.toFloat()
        val h = height.toFloat()
        when (scene) {
            HtcWeatherScene.SUNNY_DAY -> {
                drawSun(canvas, w * 0.50f, h * 0.48f, h * 0.30f, withRays = true)
            }
            HtcWeatherScene.PARTLY_CLOUDY -> {
                drawSun(canvas, w * 0.62f, h * 0.34f, h * 0.24f, withRays = true)
                drawCloud(canvas, w * 0.44f, h * 0.57f, w * 0.62f, h * 0.42f, stormy = false)
            }
            HtcWeatherScene.CLOUDY -> {
                drawCloud(canvas, w * 0.60f, h * 0.42f, w * 0.50f, h * 0.34f, stormy = false, tintCool = true)
                drawCloud(canvas, w * 0.44f, h * 0.58f, w * 0.66f, h * 0.44f, stormy = false)
            }
            HtcWeatherScene.RAIN -> {
                drawCloud(canvas, w * 0.50f, h * 0.42f, w * 0.66f, h * 0.43f, stormy = true)
                drawRainDrops(canvas, w, h)
            }
            HtcWeatherScene.THUNDERSTORM -> {
                drawCloud(canvas, w * 0.50f, h * 0.39f, w * 0.68f, h * 0.43f, stormy = true)
                drawRainDrops(canvas, w, h, sparse = true)
                drawLightningBolt(canvas, w * 0.51f, h * 0.52f, h * 0.42f)
            }
            HtcWeatherScene.SNOW -> {
                drawCloud(canvas, w * 0.50f, h * 0.40f, w * 0.64f, h * 0.41f, stormy = false, tintCool = true)
                drawSnowflakes(canvas, w, h)
            }
            HtcWeatherScene.CLEAR_NIGHT -> {
                drawMoonAndStars(canvas, w * 0.50f, h * 0.49f, h * 0.30f)
            }
        }
        return bmp
    }

    private fun drawSun(canvas: Canvas, cx: Float, cy: Float, radius: Float, withRays: Boolean) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            cx,
            cy,
            radius * 2.15f,
            intArrayOf(
                Color.argb(165, 255, 218, 85),
                Color.argb(75, 255, 175, 35),
                Color.argb(0, 255, 160, 0),
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, radius * 2.15f, paint)
        paint.shader = null

        if (withRays) {
            paint.color = Color.argb(190, 255, 224, 102)
            paint.strokeWidth = (radius * 0.14f).coerceAtLeast(2f)
            paint.strokeCap = Paint.Cap.ROUND
            val rayCount = 12
            val innerR = radius * 1.18f
            val outerR = radius * 1.52f
            for (i in 0 until rayCount) {
                val angle = Math.toRadians(i * (360.0 / rayCount))
                canvas.drawLine(
                    cx + (cos(angle) * innerR).toFloat(),
                    cy + (sin(angle) * innerR).toFloat(),
                    cx + (cos(angle) * outerR).toFloat(),
                    cy + (sin(angle) * outerR).toFloat(),
                    paint,
                )
            }
        }

        paint.shader = RadialGradient(
            cx - radius * 0.25f,
            cy - radius * 0.28f,
            radius * 1.25f,
            intArrayOf(
                Color.rgb(255, 252, 214),
                Color.rgb(255, 204, 36),
                Color.rgb(245, 132, 12),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null

        paint.color = Color.argb(140, 255, 255, 255)
        canvas.drawOval(
            RectF(cx - radius * 0.48f, cy - radius * 0.72f, cx + radius * 0.22f, cy - radius * 0.24f),
            paint,
        )
    }

    private fun drawCloud(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        width: Float,
        height: Float,
        stormy: Boolean,
        tintCool: Boolean = false,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val left = cx - width * 0.5f
        val right = cx + width * 0.5f
        val bottom = cy + height * 0.42f
        val top = cy - height * 0.52f

        fun buildCloudPath(dx: Float, dy: Float): Path {
            val p = Path()
            val baseR = height * 0.30f
            p.addRoundRect(
                RectF(left + dx, bottom - baseR * 1.85f + dy, right + dx, bottom + dy),
                baseR,
                baseR,
                Path.Direction.CW,
            )
            p.addCircle(cx - width * 0.24f + dx, bottom - height * 0.34f + dy, height * 0.32f, Path.Direction.CW)
            p.addCircle(cx - width * 0.04f + dx, bottom - height * 0.50f + dy, height * 0.42f, Path.Direction.CW)
            p.addCircle(cx + width * 0.21f + dx, bottom - height * 0.38f + dy, height * 0.34f, Path.Direction.CW)
            return p
        }

        paint.color = Color.argb(if (stormy) 115 else 85, 10, 18, 30)
        canvas.drawPath(buildCloudPath(0f, height * 0.12f), paint)

        val colors = when {
            stormy -> intArrayOf(Color.rgb(168, 180, 196), Color.rgb(112, 126, 146), Color.rgb(66, 78, 96))
            tintCool -> intArrayOf(Color.rgb(242, 247, 252), Color.rgb(208, 220, 234), Color.rgb(166, 184, 204))
            else -> intArrayOf(Color.rgb(255, 255, 255), Color.rgb(236, 243, 250), Color.rgb(192, 206, 222))
        }
        paint.shader = LinearGradient(0f, top, 0f, bottom, colors, floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(buildCloudPath(0f, 0f), paint)
        paint.shader = null

        paint.shader = RadialGradient(
            cx - width * 0.06f,
            bottom - height * 0.62f,
            height * 0.45f,
            intArrayOf(Color.argb(if (stormy) 95 else 190, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx - width * 0.04f, bottom - height * 0.52f, height * 0.36f, paint)
        paint.shader = null
    }

    private fun drawRainDrops(canvas: Canvas, w: Float, h: Float, sparse: Boolean = false) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val specs = if (sparse) {
            listOf(
                Triple(0.32f, 0.72f, 0.085f),
                Triple(0.68f, 0.72f, 0.085f),
                Triple(0.38f, 0.87f, 0.075f),
                Triple(0.64f, 0.86f, 0.075f),
            )
        } else {
            listOf(
                Triple(0.32f, 0.72f, 0.085f),
                Triple(0.45f, 0.76f, 0.095f),
                Triple(0.58f, 0.72f, 0.085f),
                Triple(0.70f, 0.77f, 0.080f),
                Triple(0.38f, 0.88f, 0.080f),
                Triple(0.52f, 0.90f, 0.085f),
                Triple(0.65f, 0.88f, 0.075f),
            )
        }
        for ((fx, fy, fr) in specs) {
            val x = w * fx
            val y = h * fy
            val r = h * fr
            val path = Path().apply {
                moveTo(x + r * 0.25f, y - r * 1.15f)
                quadTo(x + r * 0.95f, y + r * 0.15f, x, y + r * 0.75f)
                quadTo(x - r * 0.95f, y + r * 0.15f, x + r * 0.25f, y - r * 1.15f)
                close()
            }
            paint.shader = LinearGradient(x, y - r, x, y + r, Color.rgb(138, 222, 255), Color.rgb(22, 132, 214), Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)
            paint.shader = null
            paint.color = Color.argb(190, 255, 255, 255)
            canvas.drawCircle(x - r * 0.16f, y + r * 0.08f, r * 0.18f, paint)
        }
    }

    private fun drawLightningBolt(canvas: Canvas, cx: Float, topY: Float, boltH: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path().apply {
            moveTo(cx + boltH * 0.08f, topY)
            lineTo(cx - boltH * 0.22f, topY + boltH * 0.46f)
            lineTo(cx + boltH * 0.02f, topY + boltH * 0.46f)
            lineTo(cx - boltH * 0.16f, topY + boltH)
            lineTo(cx + boltH * 0.26f, topY + boltH * 0.36f)
            lineTo(cx + boltH * 0.02f, topY + boltH * 0.36f)
            close()
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (boltH * 0.14f).coerceAtLeast(3f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.argb(120, 255, 220, 60)
        canvas.drawPath(path, paint)

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, topY, 0f, topY + boltH, Color.rgb(255, 252, 190), Color.rgb(255, 188, 0), Shader.TileMode.CLAMP)
        canvas.drawPath(path, paint)
        paint.shader = null
    }

    private fun drawSnowflakes(canvas: Canvas, w: Float, h: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        val flakes = listOf(
            Triple(0.32f, 0.74f, 0.075f),
            Triple(0.50f, 0.77f, 0.095f),
            Triple(0.68f, 0.74f, 0.075f),
            Triple(0.40f, 0.89f, 0.068f),
            Triple(0.60f, 0.89f, 0.072f),
        )
        for ((fx, fy, fr) in flakes) {
            val x = w * fx
            val y = h * fy
            val r = h * fr
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(80, 200, 232, 255)
            canvas.drawCircle(x, y, r * 1.15f, paint)

            paint.style = Paint.Style.STROKE
            paint.color = Color.WHITE
            paint.strokeWidth = (r * 0.24f).coerceAtLeast(1.5f)
            for (k in 0 until 3) {
                val a = Math.toRadians(k * 60.0)
                val dx = (cos(a) * r).toFloat()
                val dy = (sin(a) * r).toFloat()
                canvas.drawLine(x - dx, y - dy, x + dx, y + dy, paint)
            }
        }
    }

    private fun drawMoonAndStars(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            cx,
            cy,
            radius * 2.0f,
            intArrayOf(
                Color.argb(120, 190, 222, 255),
                Color.argb(40, 120, 175, 255),
                Color.argb(0, 80, 130, 220),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, radius * 2.0f, paint)
        paint.shader = null

        val outer = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        val cutout = Path().apply {
            addCircle(cx + radius * 0.44f, cy - radius * 0.22f, radius * 0.86f, Path.Direction.CW)
        }
        outer.op(cutout, Path.Op.DIFFERENCE)
        paint.shader = LinearGradient(
            cx - radius,
            cy - radius,
            cx + radius,
            cy + radius,
            Color.rgb(255, 252, 224),
            Color.rgb(232, 212, 132),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(outer, paint)
        paint.shader = null

        val stars = listOf(
            Triple(cx + radius * 0.82f, cy - radius * 0.56f, radius * 0.24f),
            Triple(cx + radius * 1.15f, cy + radius * 0.16f, radius * 0.18f),
            Triple(cx - radius * 1.12f, cy - radius * 0.45f, radius * 0.16f),
        )
        paint.color = Color.rgb(255, 252, 225)
        for ((sx, sy, sr) in stars) {
            val star = Path().apply {
                moveTo(sx, sy - sr)
                quadTo(sx, sy, sx + sr, sy)
                quadTo(sx, sy, sx, sy + sr)
                quadTo(sx, sy, sx - sr, sy)
                quadTo(sx, sy, sx, sy - sr)
                close()
            }
            canvas.drawPath(star, paint)
        }
    }
}
