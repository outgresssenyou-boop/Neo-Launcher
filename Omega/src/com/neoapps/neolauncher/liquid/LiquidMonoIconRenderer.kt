/*
 * This file is part of Neo Launcher
 * Copyright (c) 2026   Neo Launcher Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */

package com.neoapps.neolauncher.liquid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Converts any Android launcher [Drawable] into a crisp frosted-white monochrome glyph wrapped
 * in a transparent-background [AdaptiveIconDrawable] so Launcher3's `BaseIconFactory` preserves
 * full transparency (never boxing it inside an opaque badge) and centers it cleanly inside both
 * floating icons and Liquid Glass chips.
 *
 * Uses a 3-tier extraction pipeline:
 * 1. Official Android 13+ [AdaptiveIconDrawable.getMonochrome] layer.
 * 2. Adaptive foreground layer with automatic inner-symbol vs silhouette detection.
 * 3. Legacy / full-bleed background-removal or etched-edge contour fallback.
 */
object LiquidMonoIconRenderer {

    fun toAdaptiveWhiteMonoDrawable(context: Context, source: Drawable, sizePx: Int = 192): Drawable {
        val glyphBitmap = extractWhiteMonoGlyph(source, sizePx)
        val bmpDrawable = BitmapDrawable(context.resources, glyphBitmap)
        // AdaptiveIconDrawable displays the central 72dp of a 108dp canvas (18dp inset = 1/6).
        // Insetting our glyph drawable by 1/6 maps its full size directly onto the visible 72dp area.
        val insetForeground = InsetDrawable(bmpDrawable, 1f / 6f)
        return AdaptiveIconDrawable(ColorDrawable(Color.TRANSPARENT), insetForeground)
    }

    fun extractWhiteMonoGlyph(drawable: Drawable, sizePx: Int = 192): Bitmap {
        val workSize = 128
        val (sourceBmp, isPureMonochrome) = rasterizeGlyphSource(drawable, workSize)
        val pixels = IntArray(workSize * workSize)
        sourceBmp.getPixels(pixels, 0, workSize, 0, 0, workSize, workSize)
        val alphaMask = computeAlphaMask(
            pixels = pixels,
            width = workSize,
            height = workSize,
            isPureMonochrome = isPureMonochrome,
        )
        return renderFrostedGlyphBitmap(
            alphaMask = alphaMask,
            width = workSize,
            height = workSize,
            outSizePx = sizePx.coerceAtLeast(48),
        )
    }

    private fun rasterizeGlyphSource(drawable: Drawable, sizePx: Int): Pair<Bitmap, Boolean> {
        if (drawable is AdaptiveIconDrawable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val mono = runCatching { drawable.monochrome }.getOrNull()
                if (mono != null) {
                    val bmp = drawAdaptiveLayerCropped(mono, sizePx, cropFrac = 0.17f)
                    if (hasVisiblePixels(bmp)) return bmp to true
                }
            }
            val fg = runCatching { drawable.foreground }.getOrNull()
            if (fg != null) {
                val bmp = drawAdaptiveLayerCropped(fg, sizePx, cropFrac = 0.15f)
                if (hasVisiblePixels(bmp)) return bmp to false
            }
        }
        return drawableToBitmap(drawable, sizePx) to false
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val copy = drawable.constantState?.newDrawable()?.mutate()
        if (copy != null) {
            copy.setBounds(0, 0, sizePx, sizePx)
            copy.draw(canvas)
        } else {
            synchronized(drawable) {
                val oldBounds = Rect(drawable.bounds)
                drawable.setBounds(0, 0, sizePx, sizePx)
                drawable.draw(canvas)
                drawable.bounds = oldBounds
            }
        }
        return bmp
    }

    private fun drawAdaptiveLayerCropped(layer: Drawable, sizePx: Int, cropFrac: Float): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val fullSpan = (sizePx / (1f - 2f * cropFrac)).roundToInt().coerceAtLeast(sizePx)
        val offset = (sizePx - fullSpan) / 2
        val copy = layer.constantState?.newDrawable()?.mutate()
        if (copy != null) {
            copy.setBounds(offset, offset, offset + fullSpan, offset + fullSpan)
            copy.draw(canvas)
        } else {
            synchronized(layer) {
                val oldBounds = Rect(layer.bounds)
                layer.setBounds(offset, offset, offset + fullSpan, offset + fullSpan)
                layer.draw(canvas)
                layer.bounds = oldBounds
            }
        }
        return bmp
    }

    private fun hasVisiblePixels(bmp: Bitmap): Boolean {
        val step = max(1, bmp.width / 24)
        var visible = 0
        for (y in 0 until bmp.height step step) {
            for (x in 0 until bmp.width step step) {
                if (((bmp.getPixel(x, y) ushr 24) and 0xFF) >= 32) {
                    visible++
                    if (visible >= 4) return true
                }
            }
        }
        return false
    }

    internal fun computeAlphaMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        isPureMonochrome: Boolean,
    ): IntArray {
        val total = width * height
        val out = IntArray(total)
        if (total == 0) return out

        if (isPureMonochrome) {
            for (i in 0 until total) {
                out[i] = (pixels[i] ushr 24) and 0xFF
            }
            return out
        }

        var opaqueCount = 0
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val a = (pixels[rowOff + x] ushr 24) and 0xFF
                if (a >= 28) {
                    opaqueCount++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (opaqueCount == 0) return out

        val opaqueFrac = opaqueCount.toFloat() / total.toFloat()
        val fullBleed = opaqueFrac >= 0.62f

        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var sampleCount = 0
        val boxW = (maxX - minX + 1).coerceAtLeast(1)
        val boxH = (maxY - minY + 1).coerceAtLeast(1)
        val ringX = max(2, (boxW * 0.14f).roundToInt())
        val ringY = max(2, (boxH * 0.14f).roundToInt())

        for (y in minY..maxY) {
            val rowOff = y * width
            val onOuterY = (y - minY) < ringY || (maxY - y) < ringY
            for (x in minX..maxX) {
                val onOuterX = (x - minX) < ringX || (maxX - x) < ringX
                val p = pixels[rowOff + x]
                val a = (p ushr 24) and 0xFF
                if (a < 140) continue
                val isEdgeOfShape = onOuterX || onOuterY || hasTransparentNeighbor(pixels, width, height, x, y)
                if (isEdgeOfShape) {
                    sumR += (p ushr 16) and 0xFF
                    sumG += (p ushr 8) and 0xFF
                    sumB += p and 0xFF
                    sampleCount++
                }
            }
        }

        if (sampleCount == 0) {
            for (i in 0 until total) {
                out[i] = (pixels[i] ushr 24) and 0xFF
            }
            return out
        }

        val bgR = (sumR / sampleCount).toFloat()
        val bgG = (sumG / sampleCount).toFloat()
        val bgB = (sumB / sampleCount).toFloat()
        val bgLum = pixelLuminance(bgR, bgG, bgB)

        val contrasts = FloatArray(total)
        val hist = IntArray(64)
        var highContrastCount = 0
        for (i in 0 until total) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            if (a < 28) continue
            val r = ((p ushr 16) and 0xFF).toFloat()
            val g = ((p ushr 8) and 0xFF).toFloat()
            val b = (p and 0xFF).toFloat()
            val dr = r - bgR
            val dg = g - bgG
            val db = b - bgB
            val colorDist = sqrt(dr * dr + dg * dg + db * db) / 441.67296f
            val lumDiff = abs(pixelLuminance(r, g, b) - bgLum)
            val c = max(colorDist, lumDiff * 1.12f).coerceIn(0f, 1f)
            contrasts[i] = c
            val bucket = (c * 63f).roundToInt().coerceIn(0, 63)
            hist[bucket]++
            if (c >= 0.24f) highContrastCount++
        }

        val targetP90 = (opaqueCount * 0.90f).roundToInt()
        var running = 0
        var p90Contrast = 0f
        for (b in 0 until 64) {
            running += hist[b]
            if (running >= targetP90) {
                p90Contrast = b / 63f
                break
            }
        }

        val innerSymbolFrac = highContrastCount.toFloat() / opaqueCount.toFloat()
        val hasDistinctInnerSymbol = p90Contrast >= 0.28f && innerSymbolFrac in 0.05f..0.68f

        if (fullBleed || hasDistinctInnerSymbol) {
            val threshold = (p90Contrast * 0.44f).coerceIn(0.14f, 0.34f)
            val low = threshold * 0.70f
            val high = (threshold * 1.28f).coerceAtMost(0.95f)
            val span = (high - low).coerceAtLeast(0.05f)
            val badgeHalo = if (fullBleed) 0f else 0.15f
            var strongPixels = 0

            for (i in 0 until total) {
                val a = (pixels[i] ushr 24) and 0xFF
                if (a < 28) continue
                val t = ((contrasts[i] - low) / span).coerceIn(0f, 1f)
                val smooth = t * t * (3f - 2f * t)
                val combined = max(smooth, badgeHalo)
                out[i] = ((a / 255f) * combined * 255f).roundToInt().coerceIn(0, 255)
                if (smooth >= 0.5f) strongPixels++
            }

            val extractedFrac = strongPixels.toFloat() / total.toFloat()
            if (!fullBleed || extractedFrac in 0.03f..0.76f) {
                return out
            }
            return computeEtchedEdgeMask(pixels, width, height)
        }

        for (i in 0 until total) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            if (a < 20) continue
            val r = ((p ushr 16) and 0xFF).toFloat()
            val g = ((p ushr 8) and 0xFF).toFloat()
            val b = (p and 0xFF).toFloat()
            val lum = pixelLuminance(r, g, b)
            val depthBoost = 0.86f + 0.14f * lum
            out[i] = (a * depthBoost).roundToInt().coerceIn(0, 255)
        }
        return out
    }

    private fun computeEtchedEdgeMask(pixels: IntArray, width: Int, height: Int): IntArray {
        val total = width * height
        val lum = FloatArray(total)
        for (i in 0 until total) {
            val p = pixels[i]
            val a = ((p ushr 24) and 0xFF) / 255f
            val r = ((p ushr 16) and 0xFF).toFloat()
            val g = ((p ushr 8) and 0xFF).toFloat()
            val b = (p and 0xFF).toFloat()
            lum[i] = pixelLuminance(r, g, b) * a
        }
        val out = IntArray(total)
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val srcA = ((pixels[idx] ushr 24) and 0xFF) / 255f
                if (srcA < 0.1f) continue
                val gx = -lum[idx - width - 1] + lum[idx - width + 1] -
                    2f * lum[idx - 1] + 2f * lum[idx + 1] -
                    lum[idx + width - 1] + lum[idx + width + 1]
                val gy = -lum[idx - width - 1] - 2f * lum[idx - width] - lum[idx - width + 1] +
                    lum[idx + width - 1] + 2f * lum[idx + width] + lum[idx + width + 1]
                val mag = sqrt(gx * gx + gy * gy)
                val edge = ((mag - 0.14f) / 0.45f).coerceIn(0f, 1f)
                val highlight = ((lum[idx] - 0.62f) / 0.34f).coerceIn(0f, 1f) * 0.72f
                val v = max(edge, highlight) * srcA
                out[idx] = (v * 255f).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    private fun hasTransparentNeighbor(
        pixels: IntArray,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
    ): Boolean {
        if (x == 0 || y == 0 || x == width - 1 || y == height - 1) return true
        val idx = y * width + x
        return ((pixels[idx - 1] ushr 24) and 0xFF) < 60 ||
            ((pixels[idx + 1] ushr 24) and 0xFF) < 60 ||
            ((pixels[idx - width] ushr 24) and 0xFF) < 60 ||
            ((pixels[idx + width] ushr 24) and 0xFF) < 60
    }

    private fun pixelLuminance(r: Float, g: Float, b: Float): Float =
        (0.299f * r + 0.587f * g + 0.114f * b) / 255f

    private fun renderFrostedGlyphBitmap(
        alphaMask: IntArray,
        width: Int,
        height: Int,
        outSizePx: Int,
    ): Bitmap {
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        val maskPixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val a = alphaMask[row + x].coerceIn(0, 255)
                maskPixels[row + x] = (a shl 24) or 0x00FFFFFF
                if (a >= 36) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val maskBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        maskBmp.setPixels(maskPixels, 0, width, 0, 0, width, height)

        val result = Bitmap.createBitmap(outSizePx, outSizePx, Bitmap.Config.ARGB_8888)
        if (maxX < minX || maxY < minY) return result

        val srcRect = Rect(
            (minX - 1).coerceAtLeast(0),
            (minY - 1).coerceAtLeast(0),
            (maxX + 2).coerceAtMost(width),
            (maxY + 2).coerceAtMost(height),
        )
        val contentW = srcRect.width().coerceAtLeast(1).toFloat()
        val contentH = srcRect.height().coerceAtLeast(1).toFloat()
        // 72% centered fill leaves a crisp optical bezel ring when floating inside Liquid Glass chips.
        val targetSpan = outSizePx * 0.72f
        val scale = min(targetSpan / contentW, targetSpan / contentH)
        val dstW = contentW * scale
        val dstH = contentH * scale
        val dstLeft = (outSizePx - dstW) * 0.5f
        val dstTop = (outSizePx - dstH) * 0.5f
        val dstRect = RectF(dstLeft, dstTop, dstLeft + dstW, dstTop + dstH)

        val scaledMask = Bitmap.createBitmap(outSizePx, outSizePx, Bitmap.Config.ARGB_8888)
        val maskCanvas = Canvas(scaledMask)
        val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        maskCanvas.drawBitmap(maskBmp, srcRect, dstRect, filterPaint)

        val canvas = Canvas(result)

        val shadowMask = scaledMask.extractAlpha()
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(86, 0, 0, 0)
            maskFilter = BlurMaskFilter(max(1.5f, outSizePx * 0.028f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawBitmap(shadowMask, 0f, outSizePx * 0.024f, shadowPaint)

        val layerId = canvas.saveLayer(0f, 0f, outSizePx.toFloat(), outSizePx.toFloat(), null)
        val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                dstRect.left,
                dstRect.top,
                dstRect.right,
                dstRect.bottom,
                intArrayOf(
                    Color.argb(252, 255, 255, 255),
                    Color.argb(238, 242, 248, 255),
                    Color.argb(206, 214, 228, 242),
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, outSizePx.toFloat(), outSizePx.toFloat(), gradientPaint)
        val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        canvas.drawBitmap(scaledMask, 0f, 0f, clipPaint)
        canvas.restoreToCount(layerId)

        return result
    }
}
