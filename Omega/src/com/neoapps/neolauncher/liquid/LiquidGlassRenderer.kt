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
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Android View/Canvas AGSL Liquid Glass shader renderer supporting both:
 * - [Mode.CHIP]: steeper convex water-droplet refraction for app icons & nested folder icon chips
 * - [Mode.PLATE]: broad optical lens refraction for large folders & custom Liquid Glass widgets
 *
 * Falls back gracefully to a glossy translucent water-droplet surface with diagonal specular rim
 * when no wallpaper image has been imported yet or on Android 11–12 (API 30–32).
 */
class LiquidGlassSurfacePainter(
    private val mode: Mode = Mode.CHIP,
) {
    enum class Mode {
        CHIP,
        PLATE,
    }

    private var boundGeneration = -1
    private var boundViewportW = -1
    private var boundViewportH = -1

    private var runtimeShader: Any? = null
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val tmpRect = RectF()

    fun draw(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        windowOriginX: Float,
        windowOriginY: Float,
        opacity: Float,
        tintColor: Int = DEFAULT_TINT,
    ) {
        val alpha = opacity.coerceIn(0f, 1f)
        if (width <= 1f || height <= 1f || alpha <= 0.01f) return
        val r = min(cornerRadiusPx, min(width, height) * 0.5f).coerceAtLeast(1f)

        // Subtle elevated contact shadow under the floating glass droplet / plate.
        val shadowOffsetY = if (mode == Mode.CHIP) 2.2f else 3.5f
        val shadowSpread = if (mode == Mode.CHIP) 1.2f else 1.8f
        shadowPaint.color = Color.argb(((if (mode == Mode.CHIP) 62f else 52f) * alpha).toInt(), 0, 0, 0)
        tmpRect.set(
            left - shadowSpread,
            top + shadowOffsetY,
            left + width + shadowSpread,
            top + height + shadowOffsetY + shadowSpread * 0.5f,
        )
        canvas.drawRoundRect(tmpRect, r + shadowSpread, r + shadowSpread, shadowPaint)

        val sharp = LiquidGlassBackdropManager.sharpBitmap
        val blurred = LiquidGlassBackdropManager.blurredBitmap
        val viewW = LiquidGlassBackdropManager.viewportWidth
        val viewH = LiquidGlassBackdropManager.viewportHeight
        val gen = LiquidGlassBackdropManager.generation

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            canvas.isHardwareAccelerated &&
            sharp != null &&
            !sharp.isRecycled &&
            blurred != null &&
            !blurred.isRecycled &&
            viewW > 0 &&
            viewH > 0
        ) {
            if (ensureShaderBound(sharp, blurred, viewW, viewH, gen)) {
                val drawn = runCatching {
                    drawAgsl(
                        canvas = canvas,
                        left = left,
                        top = top,
                        width = width,
                        height = height,
                        cornerRadiusPx = r,
                        originX = windowOriginX - LiquidGlassBackdropManager.viewportOriginX,
                        originY = windowOriginY - LiquidGlassBackdropManager.viewportOriginY,
                        opacity = alpha,
                        tintColor = tintColor,
                    )
                    true
                }.getOrDefault(false)
                if (drawn) return
            }
        }

        drawFallback(canvas, left, top, width, height, r, alpha)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ensureShaderBound(
        sharp: Bitmap,
        blurred: Bitmap,
        viewW: Int,
        viewH: Int,
        gen: Int,
    ): Boolean {
        if (runtimeShader != null &&
            boundGeneration == gen &&
            boundViewportW == viewW &&
            boundViewportH == viewH
        ) {
            return true
        }
        return runCatching {
            val src = if (mode == Mode.CHIP) LIQUID_GLASS_CHIP_AGSL else LIQUID_GLASS_PLATE_AGSL
            val shader = RuntimeShader(src)
            val sharpShader = BitmapShader(sharp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(computeCoverMatrix(sharp.width, sharp.height, viewW, viewH))
            }
            val blurShader = BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(computeCoverMatrix(blurred.width, blurred.height, viewW, viewH))
            }
            shader.setInputShader("uSharpBg", sharpShader)
            shader.setInputShader("uBlurBg", blurShader)
            shaderPaint.shader = shader
            runtimeShader = shader
            boundGeneration = gen
            boundViewportW = viewW
            boundViewportH = viewH
            true
        }.getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgsl(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        originX: Float,
        originY: Float,
        opacity: Float,
        tintColor: Int,
    ) {
        val shader = runtimeShader as? RuntimeShader ?: return
        shader.setFloatUniform("uSize", width, height)
        shader.setFloatUniform("uOrigin", originX, originY)
        shader.setFloatUniform("uRadius", cornerRadiusPx)
        shader.setFloatUniform("uOpacity", opacity)
        shader.setFloatUniform(
            "uTilt",
            LiquidGlassBackdropManager.tiltX,
            LiquidGlassBackdropManager.tiltY,
        )
        if (mode == Mode.PLATE) {
            shader.setFloatUniform(
                "uTint",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                1f,
            )
        }
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.drawRect(0f, 0f, width, height, shaderPaint)
        canvas.restoreToCount(save)
    }

    private fun drawFallback(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        r: Float,
        alpha: Float,
    ) {
        tmpRect.set(left, top, left + width, top + height)
        fallbackFillPaint.shader = LinearGradient(
            left,
            top,
            left,
            top + height,
            intArrayOf(
                Color.argb((74f * alpha).toInt(), 255, 255, 255),
                Color.argb((30f * alpha).toInt(), 220, 232, 248),
                Color.argb((46f * alpha).toInt(), 240, 246, 255),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(tmpRect, r, r, fallbackFillPaint)

        val strokeW = if (mode == Mode.CHIP) 2.2f else 2.8f
        fallbackBorderPaint.strokeWidth = strokeW
        fallbackBorderPaint.shader = LinearGradient(
            left,
            top,
            left + width,
            top + height,
            intArrayOf(
                Color.argb((215f * alpha).toInt(), 255, 255, 255),
                Color.argb((34f * alpha).toInt(), 255, 255, 255),
                Color.argb((150f * alpha).toInt(), 240, 248, 255),
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        tmpRect.inset(strokeW * 0.5f, strokeW * 0.5f)
        canvas.drawRoundRect(tmpRect, (r - strokeW * 0.5f).coerceAtLeast(1f), (r - strokeW * 0.5f).coerceAtLeast(1f), fallbackBorderPaint)
    }

    companion object {
        private const val DEFAULT_TINT = 0xFF1A2230.toInt()

        internal fun computeCoverMatrix(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Matrix {
            val m = Matrix()
            if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) return m
            val scale = max(dstW.toFloat() / srcW.toFloat(), dstH.toFloat() / srcH.toFloat())
            val dx = (dstW - srcW * scale) * 0.5f
            val dy = (dstH - srcH * scale) * 0.5f
            m.setScale(scale, scale)
            m.postTranslate(dx, dy)
            return m
        }

        private const val LIQUID_GLASS_CHIP_AGSL = """
uniform shader uSharpBg;
uniform shader uBlurBg;
uniform float2 uSize;
uniform float2 uOrigin;
uniform float uRadius;
uniform float uOpacity;
uniform float2 uTilt;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

float2 sdNormal(float2 p, float2 b, float r) {
    float eps = 1.2;
    float dx = sdRoundBox(p + float2(eps, 0.0), b, r) - sdRoundBox(p - float2(eps, 0.0), b, r);
    float dy = sdRoundBox(p + float2(0.0, eps), b, r) - sdRoundBox(p - float2(0.0, eps), b, r);
    float2 g = float2(dx, dy);
    float len = length(g);
    return len > 0.0001 ? g / len : float2(0.0, -1.0);
}

half4 main(float2 fragCoord) {
    float2 halfSize = uSize * 0.5;
    float2 p = fragCoord - halfSize;
    float minDim = min(uSize.x, uSize.y);
    float r = clamp(uRadius, 1.0, max(1.0, minDim * 0.5 - 0.5));
    float d = sdRoundBox(p, halfSize, r);
    float shapeAlpha = 1.0 - smoothstep(-0.75, 0.75, d);
    if (shapeAlpha <= 0.001) {
        return half4(0.0);
    }

    float edgeDist = max(-d, 0.0);
    float bezel = clamp(minDim * 0.34, 10.0, 34.0);
    float rimT = 1.0 - smoothstep(0.0, bezel, edgeDist);
    float rimCurve = rimT > 0.0001 ? pow(rimT, 1.9) : 0.0;
    float2 n = sdNormal(p, halfSize, r);

    float refractStrength = (22.0 + minDim * 0.15) * (0.45 + 0.55 * uOpacity);
    float2 refractOffset = -n * (rimCurve * refractStrength) -
        p * (0.075 * (1.0 - rimT) * uOpacity) +
        float2(-uTilt.y, uTilt.x) * (2.2 * rimT);
    float2 screenPos = uOrigin + fragCoord;

    float disp = 0.25 * rimT;
    float sharpR = float(uSharpBg.eval(screenPos + refractOffset * (1.0 + disp)).r);
    float sharpG = float(uSharpBg.eval(screenPos + refractOffset).g);
    float sharpB = float(uSharpBg.eval(screenPos + refractOffset * (1.0 - disp)).b);
    float3 sharpCol = float3(sharpR, sharpG, sharpB);
    float3 blurCol = float3(uBlurBg.eval(screenPos + refractOffset * 0.45).rgb);

    float3 centerGlass = mix(blurCol, sharpCol, 0.68);
    float3 glassCol = mix(centerGlass, sharpCol, clamp(rimT * 1.25, 0.0, 1.0));

    float luma = dot(glassCol, float3(0.299, 0.587, 0.114));
    glassCol = mix(float3(luma), glassCol, 1.0 + 0.24 * uOpacity);

    glassCol = mix(glassCol, float3(0.03, 0.05, 0.09), 0.05 * uOpacity);
    glassCol += float3(0.052, 0.062, 0.076) * uOpacity;

    float rimLuma = dot(sharpCol, float3(0.299, 0.587, 0.114));
    float caustic = rimCurve * smoothstep(0.26, 0.88, rimLuma) * 0.56 * uOpacity;
    glassCol += (sharpCol * 0.70 + float3(0.30)) * caustic;

    float2 lightDir = normalize(float2(-0.62 - uTilt.y * 0.052, -0.78 + uTilt.x * 0.052));
    float topDot = max(dot(-n, lightDir), 0.0);
    float botDot = max(dot(n, lightDir), 0.0);
    float topLeftSpec = topDot > 0.0001 ? pow(topDot, 2.6) : 0.0;
    float botRightSpec = botDot > 0.0001 ? pow(botDot, 2.8) * 0.88 : 0.0;
    float rimLight = clamp(topLeftSpec + botRightSpec, 0.0, 1.0);

    float darkRefractEdge = smoothstep(1.4, 3.5, edgeDist) *
        (1.0 - smoothstep(3.5, 8.0, edgeDist)) * (1.0 - rimLight * 0.82);
    glassCol *= (1.0 - darkRefractEdge * 0.26 * uOpacity);

    float edgeLine = 1.0 - smoothstep(0.25, 2.0, edgeDist);
    float innerGlint = smoothstep(1.2, 3.6, edgeDist) *
        (1.0 - smoothstep(3.6, 8.8, edgeDist));
    float bevelSheen = (1.0 - smoothstep(0.0, bezel * 0.45, edgeDist)) * rimLight;
    float topGlow = (1.0 - smoothstep(-halfSize.y, -halfSize.y + uSize.y * 0.38, p.y)) *
        (1.0 - rimT * 0.35) * 0.13 * uOpacity;

    glassCol += float3(0.97, 0.99, 1.0) * edgeLine * (0.42 + 0.78 * rimLight) * (0.35 + 0.65 * uOpacity);
    glassCol += float3(0.92, 0.97, 1.0) * innerGlint * (0.16 + 0.40 * rimLight) * uOpacity;
    glassCol += float3(0.94, 0.98, 1.0) * bevelSheen * 0.22 * uOpacity;
    glassCol += float3(1.0, 1.0, 1.0) * topGlow;

    float3 clamped = clamp(glassCol, 0.0, 1.0);
    return half4(half3(clamped) * half(shapeAlpha), half(shapeAlpha));
}
"""

        private const val LIQUID_GLASS_PLATE_AGSL = """
uniform shader uSharpBg;
uniform shader uBlurBg;
uniform float2 uSize;
uniform float2 uOrigin;
uniform float uRadius;
uniform float uOpacity;
uniform float2 uTilt;
uniform float4 uTint;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

float2 sdNormal(float2 p, float2 b, float r) {
    float eps = 1.5;
    float dx = sdRoundBox(p + float2(eps, 0.0), b, r) - sdRoundBox(p - float2(eps, 0.0), b, r);
    float dy = sdRoundBox(p + float2(0.0, eps), b, r) - sdRoundBox(p - float2(0.0, eps), b, r);
    float2 g = float2(dx, dy);
    float len = length(g);
    return len > 0.0001 ? g / len : float2(0.0, -1.0);
}

half4 main(float2 fragCoord) {
    float2 halfSize = uSize * 0.5;
    float2 p = fragCoord - halfSize;
    float minDim = min(uSize.x, uSize.y);
    float r = clamp(uRadius, 1.0, max(1.0, minDim * 0.5 - 0.5));
    float d = sdRoundBox(p, halfSize, r);
    float shapeAlpha = 1.0 - smoothstep(-0.75, 0.75, d);
    if (shapeAlpha <= 0.001) {
        return half4(0.0);
    }

    float edgeDist = max(-d, 0.0);
    float bezel = clamp(minDim * 0.30, 18.0, 62.0);
    float rimT = 1.0 - smoothstep(0.0, bezel, edgeDist);
    float rimCurve = rimT > 0.0001 ? pow(rimT, 2.0) : 0.0;
    float2 n = sdNormal(p, halfSize, r);

    float refractStrength = (36.0 + minDim * 0.13) * (0.45 + 0.55 * uOpacity);
    float2 refractOffset = -n * (rimCurve * refractStrength) -
        p * (0.036 * (1.0 - rimT) * uOpacity) +
        float2(-uTilt.y, uTilt.x) * (2.6 * rimT);
    float2 screenPos = uOrigin + fragCoord;

    float disp = 0.24 * rimT;
    float sharpR = float(uSharpBg.eval(screenPos + refractOffset * (1.0 + disp)).r);
    float sharpG = float(uSharpBg.eval(screenPos + refractOffset).g);
    float sharpB = float(uSharpBg.eval(screenPos + refractOffset * (1.0 - disp)).b);
    float3 sharpCol = float3(sharpR, sharpG, sharpB);
    float3 blurCol = float3(uBlurBg.eval(screenPos + refractOffset * 0.48).rgb);

    float3 centerGlass = mix(blurCol, sharpCol, 0.62);
    float3 glassCol = mix(centerGlass, sharpCol, clamp(rimT * 1.20, 0.0, 1.0));

    float luma = dot(glassCol, float3(0.299, 0.587, 0.114));
    glassCol = mix(float3(luma), glassCol, 1.0 + 0.22 * uOpacity);

    glassCol = mix(glassCol, float3(0.03, 0.05, 0.09), 0.08 * uOpacity);
    glassCol = mix(glassCol, uTint.rgb, 0.035 * uOpacity);
    glassCol += float3(0.025, 0.032, 0.042) * uOpacity;

    float rimLuma = dot(sharpCol, float3(0.299, 0.587, 0.114));
    float caustic = rimCurve * smoothstep(0.28, 0.90, rimLuma) * 0.52 * uOpacity;
    glassCol += (sharpCol * 0.72 + float3(0.28)) * caustic;

    float innerRing = smoothstep(0.0, bezel * 0.52, edgeDist) *
        (1.0 - smoothstep(bezel * 0.52, bezel * 1.15, edgeDist));
    glassCol *= (1.0 - innerRing * 0.15 * uOpacity);

    float2 lightDir = normalize(float2(-0.62 - uTilt.y * 0.048, -0.78 + uTilt.x * 0.048));
    float topDot = max(dot(-n, lightDir), 0.0);
    float botDot = max(dot(n, lightDir), 0.0);
    float topLeftSpec = topDot > 0.0001 ? pow(topDot, 2.8) : 0.0;
    float botRightSpec = botDot > 0.0001 ? pow(botDot, 3.0) * 0.85 : 0.0;
    float rimLight = clamp(topLeftSpec + botRightSpec, 0.0, 1.0);

    float darkRefractEdge = smoothstep(1.8, 4.2, edgeDist) *
        (1.0 - smoothstep(4.2, 9.5, edgeDist)) * (1.0 - rimLight * 0.85);
    glassCol *= (1.0 - darkRefractEdge * 0.22 * uOpacity);

    float edgeLine = 1.0 - smoothstep(0.3, 2.4, edgeDist);
    float innerGlint = smoothstep(1.4, 4.2, edgeDist) *
        (1.0 - smoothstep(4.2, 10.5, edgeDist));
    float bevelSheen = (1.0 - smoothstep(0.0, bezel * 0.48, edgeDist)) * rimLight;
    float topGlow = (1.0 - smoothstep(-halfSize.y, -halfSize.y + uSize.y * 0.34, p.y)) *
        (1.0 - rimT * 0.40) * 0.09 * uOpacity;

    glassCol += float3(0.96, 0.99, 1.0) * edgeLine * (0.36 + 0.74 * rimLight) * (0.35 + 0.65 * uOpacity);
    glassCol += float3(0.90, 0.96, 1.0) * innerGlint * (0.14 + 0.38 * rimLight) * uOpacity;
    glassCol += float3(0.92, 0.97, 1.0) * bevelSheen * 0.24 * uOpacity;
    glassCol += float3(1.0, 1.0, 1.0) * topGlow;

    float3 clamped = clamp(glassCol, 0.0, 1.0);
    return half4(half3(clamped) * half(shapeAlpha), half(shapeAlpha));
}
"""
    }
}

/**
 * Lightweight full-screen backdrop view mounted at index 0 inside NeoLauncher's root view.
 * Draws the imported wallpaper center-cropped edge-to-edge whenever a custom wallpaper is loaded,
 * keeping pixel-exact alignment with [LiquidGlassSurfacePainter]'s AGSL shader sampling.
 */
class LiquidWallpaperBackdropView(context: Context) : View(context), LiquidGlassBackdropManager.Listener {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val drawMatrix = Matrix()
    private val loc = IntArray(2)
    private var lastBitmap: Bitmap? = null
    private var lastW = 0
    private var lastH = 0

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        LiquidGlassBackdropManager.addListener(this)
        LiquidGlassBackdropManager.ensureLoadedAsync(context)
        syncVisibilityAndMatrix()
    }

    override fun onDetachedFromWindow() {
        LiquidGlassBackdropManager.removeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (w > 0 && h > 0) {
            getLocationInWindow(loc)
            LiquidGlassBackdropManager.updateViewport(w, h, loc[0], loc[1])
            syncVisibilityAndMatrix()
        }
    }

    override fun onLiquidBackdropChanged() {
        syncVisibilityAndMatrix()
        invalidate()
    }

    private fun syncVisibilityAndMatrix() {
        val bmp = LiquidGlassBackdropManager.sharpBitmap
        val show = bmp != null && LiquidGlassConfig.shouldDrawBackdrop()
        visibility = if (show) VISIBLE else GONE
        if (bmp != null && width > 0 && height > 0) {
            if (bmp !== lastBitmap || width != lastW || height != lastH) {
                drawMatrix.set(LiquidGlassSurfacePainter.computeCoverMatrix(bmp.width, bmp.height, width, height))
                lastBitmap = bmp
                lastW = width
                lastH = height
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = LiquidGlassBackdropManager.sharpBitmap ?: return
        if (!LiquidGlassConfig.shouldDrawBackdrop()) return
        if (bmp !== lastBitmap || width != lastW || height != lastH) {
            drawMatrix.set(LiquidGlassSurfacePainter.computeCoverMatrix(bmp.width, bmp.height, width, height))
            lastBitmap = bmp
            lastW = width
            lastH = height
        }
        canvas.drawBitmap(bmp, drawMatrix, paint)
    }
}
