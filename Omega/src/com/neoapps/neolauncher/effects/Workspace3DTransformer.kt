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

package com.neoapps.neolauncher.effects

import android.view.View
import com.android.launcher3.CellLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure 3D transform output for a single workspace page at a given scroll progress.
 */
data class PageTransform3D(
    val pivotX: Float,
    val pivotY: Float,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val alpha: Float = 1f,
    val cameraDistanceMultiplier: Float = 10f,
    /**
     * Signed shading factor in [-1, 1] used to render directional 3D depth shading and edge sheen.
     */
    val shadeProgress: Float = 0f,
)

/**
 * Hardware-accelerated 3D page transformer inspired by SPB Shell 3D.
 * Computes smooth perspective rotations, orbital ring offsets, depth scaling, and angle-based shading
 * for each workspace [CellLayout].
 */
object Workspace3DTransformer {

    private const val MIN_INTENSITY = 0.3f
    private const val MAX_INTENSITY = 1.5f

    /**
     * Computes the 3D transform for a page of dimensions ([width], [height]) at [scrollProgress].
     *
     * @param effect Selected 3D transition effect.
     * @param scrollProgress 0 when centered, +1 when moved one page left, -1 when moved one page right.
     * @param width Page width in pixels.
     * @param height Page height in pixels.
     * @param intensity Effect strength multiplier in [0.3, 1.5].
     */
    @JvmStatic
    fun computeTransform(
        effect: Workspace3DEffect,
        scrollProgress: Float,
        width: Float,
        height: Float,
        intensity: Float = 1f,
    ): PageTransform3D {
        val halfW = width * 0.5f
        val halfH = height * 0.5f
        if (effect == Workspace3DEffect.NONE || width <= 0f || height <= 0f) {
            return PageTransform3D(pivotX = halfW, pivotY = halfH)
        }

        val p = scrollProgress.coerceIn(-1.5f, 1.5f)
        val absP = abs(p).coerceIn(0f, 1.5f)
        val clampedIntensity = intensity.coerceIn(MIN_INTENSITY, MAX_INTENSITY)

        return when (effect) {
            Workspace3DEffect.SPB_CAROUSEL -> {
                // Signature SPB Shell 3D curved circular ring sweep:
                // panels glide around an outer orbital arc with gentle pitch, pull-back, and depth lighting.
                val clampedAbs = absP.coerceAtMost(1f)
                val easedCurve = clampedAbs * clampedAbs
                val rotY = -36f * p * clampedIntensity
                val rotX = 6.5f * clampedAbs * clampedIntensity
                val scale = (1f - 0.14f * easedCurve * clampedIntensity).coerceAtLeast(0.68f)
                val tx = -p * width * 0.10f * clampedIntensity
                val ty = -height * 0.025f * clampedAbs * clampedIntensity
                val alpha = (1f - 0.24f * clampedAbs).coerceIn(0.45f, 1f)
                PageTransform3D(
                    pivotX = halfW,
                    pivotY = height * 0.55f,
                    rotationX = rotX,
                    rotationY = rotY,
                    scaleX = scale,
                    scaleY = scale,
                    translationX = tx,
                    translationY = ty,
                    alpha = alpha,
                    cameraDistanceMultiplier = 2.8f,
                    shadeProgress = (p * 0.72f * clampedIntensity).coerceIn(-1f, 1f),
                )
            }

            Workspace3DEffect.CUBE_OUTSIDE -> {
                // Hinge edge bulges forward toward viewer; outer edge recedes strongly into depth.
                val pivotX = if (p >= 0f) width else 0f
                val maxAngle = (74f * clampedIntensity).coerceAtMost(88f)
                val rotY = -maxAngle * p.coerceIn(-1f, 1f)
                val clampedAbs = absP.coerceAtMost(1f)
                val scale = (1f - 0.06f * sin(clampedAbs * PI).toFloat() * clampedIntensity)
                    .coerceAtLeast(0.82f)
                val alpha = (1f - 0.20f * clampedAbs).coerceIn(0.55f, 1f)
                PageTransform3D(
                    pivotX = pivotX,
                    pivotY = halfH,
                    rotationY = rotY,
                    scaleX = scale,
                    scaleY = scale,
                    alpha = alpha,
                    cameraDistanceMultiplier = 2.5f,
                    shadeProgress = (p * 0.85f * clampedIntensity).coerceIn(-1f, 1f),
                )
            }

            Workspace3DEffect.CUBE_INSIDE -> {
                // Hinge edge sinks away into the room corner; outer edge looms closer toward viewer.
                val pivotX = if (p >= 0f) width else 0f
                val maxAngle = (68f * clampedIntensity).coerceAtMost(84f)
                val rotY = maxAngle * p.coerceIn(-1f, 1f)
                val clampedAbs = absP.coerceAtMost(1f)
                val scale = (1f - 0.14f * sin(clampedAbs * PI).toFloat() * clampedIntensity)
                    .coerceAtLeast(0.76f)
                val alpha = (1f - 0.18f * clampedAbs).coerceIn(0.60f, 1f)
                PageTransform3D(
                    pivotX = pivotX,
                    pivotY = halfH,
                    rotationY = rotY,
                    scaleX = scale,
                    scaleY = scale,
                    alpha = alpha,
                    cameraDistanceMultiplier = 3.1f,
                    shadeProgress = (-p * 0.80f * clampedIntensity).coerceIn(-1f, 1f),
                )
            }

            Workspace3DEffect.CYLINDER -> {
                // Continuous vertical drum projection using circular trigonometry.
                val clampedP = p.coerceIn(-1f, 1f)
                val clampedAbs = abs(clampedP)
                val angleRad = clampedP * (PI / 3.0) * clampedIntensity.coerceAtMost(1.25f)
                val rotY = (-Math.toDegrees(angleRad)).toFloat()
                val depthFactor = cos(angleRad).toFloat().coerceIn(0.45f, 1f)
                val scale = 0.82f + 0.18f * depthFactor
                val tx = -clampedP * width * (1f - depthFactor) * 0.35f
                val alpha = (0.50f + 0.50f * depthFactor).coerceIn(0.45f, 1f)
                PageTransform3D(
                    pivotX = halfW,
                    pivotY = halfH,
                    rotationY = rotY,
                    scaleX = scale,
                    scaleY = scale,
                    translationX = tx,
                    alpha = alpha,
                    cameraDistanceMultiplier = 2.7f,
                    shadeProgress = (clampedP * 0.78f * clampedIntensity).coerceIn(-1f, 1f),
                )
            }

            Workspace3DEffect.TURNTABLE -> {
                // Fanned 3D turntable sweep around a lower pivot with perspective yaw.
                val clampedP = p.coerceIn(-1f, 1f)
                val clampedAbs = abs(clampedP)
                val rotZ = -18f * clampedP * clampedIntensity
                val rotY = -22f * clampedP * clampedIntensity
                val scale = (1f - 0.10f * clampedAbs * clampedIntensity).coerceAtLeast(0.75f)
                val ty = height * 0.05f * clampedAbs * clampedAbs * clampedIntensity
                val alpha = (1f - 0.26f * clampedAbs).coerceIn(0.45f, 1f)
                PageTransform3D(
                    pivotX = halfW,
                    pivotY = height * 1.25f,
                    rotationY = rotY,
                    rotationZ = rotZ,
                    scaleX = scale,
                    scaleY = scale,
                    translationY = ty,
                    alpha = alpha,
                    cameraDistanceMultiplier = 3.2f,
                    shadeProgress = (clampedP * 0.55f * clampedIntensity).coerceIn(-1f, 1f),
                )
            }

            Workspace3DEffect.DEPTH_STACK -> {
                // Incoming page glides over a receding tilted 3D page sinking into depth.
                val clampedP = p.coerceIn(-1f, 1f)
                if (clampedP >= 0f) {
                    val scale = (1f - 0.24f * clampedP * clampedIntensity).coerceAtLeast(0.62f)
                    val rotX = 8f * clampedP * clampedIntensity
                    val rotY = -12f * clampedP * clampedIntensity
                    val tx = clampedP * width * 0.78f
                    val alpha = (1f - 0.58f * clampedP).coerceIn(0.15f, 1f)
                    PageTransform3D(
                        pivotX = halfW,
                        pivotY = halfH,
                        rotationX = rotX,
                        rotationY = rotY,
                        scaleX = scale,
                        scaleY = scale,
                        translationX = tx,
                        alpha = alpha,
                        cameraDistanceMultiplier = 3.0f,
                        shadeProgress = (clampedP * 0.90f * clampedIntensity).coerceIn(-1f, 1f),
                    )
                } else {
                    val incoming = abs(clampedP)
                    val rotY = 10f * incoming * clampedIntensity
                    PageTransform3D(
                        pivotX = halfW,
                        pivotY = halfH,
                        rotationY = rotY,
                        scaleX = 1f,
                        scaleY = 1f,
                        translationX = 0f,
                        alpha = 1f,
                        cameraDistanceMultiplier = 3.0f,
                        shadeProgress = (clampedP * 0.30f * clampedIntensity).coerceIn(-1f, 1f),
                    )
                }
            }

            Workspace3DEffect.FLIP_3D -> {
                // Smooth 3D card flip around center Y with clean midpoint crossfade.
                val clampedP = p.coerceIn(-1f, 1f)
                val clampedAbs = abs(clampedP)
                val rotY = -180f * clampedP
                val tx = clampedP * width
                val scale = (1f - 0.16f * sin(clampedAbs * PI).toFloat() * clampedIntensity)
                    .coerceAtLeast(0.72f)
                val alpha = if (clampedAbs >= 0.5f) 0f else (1f - clampedAbs * 0.4f)
                PageTransform3D(
                    pivotX = halfW,
                    pivotY = halfH,
                    rotationY = rotY,
                    scaleX = scale,
                    scaleY = scale,
                    translationX = tx,
                    alpha = alpha,
                    cameraDistanceMultiplier = 3.5f,
                    shadeProgress = (clampedP * 1.4f * clampedIntensity).coerceIn(-1f, 1f),
                )
            }

            Workspace3DEffect.NONE -> PageTransform3D(pivotX = halfW, pivotY = halfH)
        }
    }

    /**
     * Applies a 3D transition transform directly to a workspace [CellLayout].
     */
    @JvmStatic
    fun applyToPage(
        page: CellLayout,
        scrollProgress: Float,
        effect: Workspace3DEffect,
        intensity: Float,
        depthShadingEnabled: Boolean,
    ) {
        if (effect == Workspace3DEffect.NONE) {
            resetPage(page)
            return
        }

        val width = page.measuredWidth.toFloat()
        val height = page.measuredHeight.toFloat()
        if (width <= 0f || height <= 0f) {
            resetPage(page)
            return
        }

        val t = computeTransform(
            effect = effect,
            scrollProgress = scrollProgress,
            width = width,
            height = height,
            intensity = intensity,
        )

        // View.setCameraDistance expects pixels directly; width is already in pixels,
        // so multiplying by density again flattened perspective ~3x too far away.
        page.cameraDistance = width * t.cameraDistanceMultiplier
        page.pivotX = t.pivotX
        page.pivotY = t.pivotY
        page.rotationX = t.rotationX
        page.rotationY = t.rotationY
        page.rotation = t.rotationZ
        page.scaleX = t.scaleX
        page.scaleY = t.scaleY
        page.translationX = t.translationX
        page.translationY = t.translationY
        page.alpha = t.alpha
        page.set3DShadeProgress(if (depthShadingEnabled) t.shadeProgress else 0f)
    }

    /**
     * Cleanly resets all 3D transform properties on a [View] (and 3D shade on [CellLayout]).
     */
    @JvmStatic
    fun resetPage(view: View) {
        if (view.measuredWidth > 0 && view.measuredHeight > 0) {
            view.pivotX = view.measuredWidth * 0.5f
            view.pivotY = view.measuredHeight * 0.5f
        }
        view.rotationX = 0f
        view.rotationY = 0f
        view.rotation = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.alpha = 1f
        if (view is CellLayout) {
            view.set3DShadeProgress(0f)
        }
    }
}
