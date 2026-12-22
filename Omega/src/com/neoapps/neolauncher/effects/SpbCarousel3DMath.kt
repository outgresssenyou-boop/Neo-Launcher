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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Projected 3D state of a single home screen panel on the SPB 3D Carousel ring.
 */
data class CarouselPanelProjection(
    val pageIndex: Int,
    /** Normalized angle relative to the front center in radians, wrapped to [-PI, PI]. */
    val relativeAngleRad: Float,
    /** Projected center X in view coordinates. */
    val screenX: Float,
    /** Projected center Y in view coordinates. */
    val screenY: Float,
    /** Perspective scale factor (largest at front, smallest at rear). */
    val scale: Float,
    /** Depth normalized in [0, 1] where 1 is front-most and 0 is rear-most. */
    val depthFactor: Float,
    /** 3D Y-axis rotation in degrees so the panel faces tangentially along the ring. */
    val rotationYDeg: Float,
    /** 3D X-axis viewing pitch in degrees. */
    val rotationXDeg: Float,
    /** Panel opacity based on depth and ring visibility. */
    val alpha: Float,
    /** Approximate projected panel half-width for hit testing. */
    val projectedHalfWidth: Float,
    /** Approximate projected panel half-height for hit testing. */
    val projectedHalfHeight: Float,
)

/**
 * Pure math utilities for the SPB Shell 3D circular carousel projection, Z-sorting, and ring snapping.
 */
object SpbCarousel3DMath {

    private const val TWO_PI = (2.0 * PI).toFloat()

    /**
     * Wraps an angle in radians to [-PI, PI].
     */
    @JvmStatic
    fun wrapAngleRad(angleRad: Float): Float {
        var a = angleRad % TWO_PI
        if (a > PI) a -= TWO_PI
        if (a < -PI) a += TWO_PI
        return a
    }

    /**
     * Returns the index of the panel currently closest to the front of the carousel.
     */
    @JvmStatic
    fun nearestPageIndex(carouselAngleRad: Float, pageCount: Int): Int {
        if (pageCount <= 1) return 0
        val step = TWO_PI / pageCount
        val rawIndex = (carouselAngleRad / step).roundToInt()
        return ((rawIndex % pageCount) + pageCount) % pageCount
    }

    /**
     * Computes the target carousel angle (closest to [currentAngleRad]) that places [targetPage]
     * squarely at the front of the ring.
     */
    @JvmStatic
    fun shortestTargetAngle(currentAngleRad: Float, targetPage: Int, pageCount: Int): Float {
        if (pageCount <= 1) return 0f
        val step = TWO_PI / pageCount
        val baseTarget = targetPage * step
        val delta = wrapAngleRad(baseTarget - currentAngleRad)
        return currentAngleRad + delta
    }

    /**
     * Projects all panels onto the 3D carousel ring and returns them sorted back-to-front
     * (painter's order by [CarouselPanelProjection.depthFactor]).
     *
     * @param pageCount Total number of real workspace pages (>= 1).
     * @param carouselAngleRad Current rotation angle of the carousel ring in radians.
     * @param openProgress Entry/exit progress in [0, 1] (0 = full-screen front panel, 1 = full 3D carousel).
     * @param centerX View center X in pixels.
     * @param centerY View center Y in pixels.
     * @param panelBaseWidth Base unscaled panel width in pixels.
     * @param panelBaseHeight Base unscaled panel height in pixels.
     * @param pitchDeg Viewing tilt angle of the carousel ring in degrees (typically 14..32).
     * @param rollTiltDeg Subtle horizontal camera yaw from gyroscope tilt in degrees.
     * @param intensity Effect strength multiplier in [0.3, 1.5].
     */
    @JvmStatic
    fun projectPanels(
        pageCount: Int,
        carouselAngleRad: Float,
        openProgress: Float,
        centerX: Float,
        centerY: Float,
        panelBaseWidth: Float,
        panelBaseHeight: Float,
        pitchDeg: Float = 18f,
        rollTiltDeg: Float = 0f,
        intensity: Float = 1f,
    ): List<CarouselPanelProjection> {
        if (pageCount <= 0) return emptyList()

        val progress = openProgress.coerceIn(0f, 1f)
        val clampedIntensity = intensity.coerceIn(0.3f, 1.5f)
        val step = if (pageCount == 1) 0f else TWO_PI / pageCount

        // Radius adapts cleanly to panel count so 2..9 pages all look balanced on screen.
        val countScale = when {
            pageCount <= 2 -> 0.56f
            pageCount == 3 -> 0.72f
            pageCount == 4 -> 0.84f
            else -> (0.88f + (pageCount - 4).coerceAtMost(5) * 0.055f)
        }
        val ringRadiusX = panelBaseWidth * countScale * (0.85f + 0.15f * clampedIntensity) * progress
        val pitchRad = Math.toRadians((pitchDeg * progress).toDouble()).toFloat()
        val ringRadiusY = ringRadiusX * sin(pitchRad) * 0.62f
        val cameraDepth = panelBaseWidth * (2.65f - 0.35f * clampedIntensity).coerceAtLeast(1.75f)

        val frontScaleAtOpen = when {
            pageCount <= 3 -> 0.62f
            pageCount <= 5 -> 0.57f
            else -> 0.52f
        }
        val baseFrontScale = 1f - (1f - frontScaleAtOpen) * progress

        val results = ArrayList<CarouselPanelProjection>(pageCount)
        for (i in 0 until pageCount) {
            val relAngle = wrapAngleRad(i * step - carouselAngleRad)
            val sinA = sin(relAngle)
            val cosA = cos(relAngle) // +1 at front, -1 at rear

            // Depth normalized to [0, 1] (1 = front, 0 = rear).
            val depthFactor = ((cosA + 1f) * 0.5f).coerceIn(0f, 1f)

            // Perspective scale relative to front slot.
            val zDistance = ringRadiusX * (1f - cosA)
            val perspRatio = cameraDepth / (cameraDepth + zDistance)
            val scale = baseFrontScale * (1f - progress + progress * perspRatio)

            val xOffset = ringRadiusX * sinA * perspRatio +
                (rollTiltDeg * 2.4f * progress * (0.4f + 0.6f * depthFactor))
            // Front sits slightly lower on screen, rear sits higher to create the iconic tilted 3D ring.
            val yOffset = ringRadiusY * cosA - panelBaseHeight * 0.04f * progress

            // Tangential rotation along the ring cylinder.
            val tangentRotY = (-Math.toDegrees(relAngle.toDouble()).toFloat() * 0.62f * progress)
                .coerceIn(-76f, 76f) + rollTiltDeg * 0.5f * progress
            val panelRotX = (pitchDeg * 0.32f * (1f - 0.5f * depthFactor) * progress)

            // Smooth atmospheric fade for rear panels while keeping them clearly visible.
            val rearAlpha = 0.42f + 0.58f * depthFactor
            val alpha = if (progress < 0.001f) {
                if (abs(relAngle) < 0.01f) 1f else 0f
            } else {
                val entryFade = if (abs(relAngle) < 0.02f) 1f else (progress * 1.4f).coerceIn(0f, 1f)
                (rearAlpha * entryFade).coerceIn(0f, 1f)
            }

            // Approximate screen footprint for tap hit-testing.
            val foreshorten = cos(Math.toRadians(tangentRotY.toDouble())).toFloat().coerceAtLeast(0.32f)
            val halfW = panelBaseWidth * scale * 0.5f * foreshorten
            val halfH = panelBaseHeight * scale * 0.5f

            results.add(
                CarouselPanelProjection(
                    pageIndex = i,
                    relativeAngleRad = relAngle,
                    screenX = centerX + xOffset,
                    screenY = centerY + yOffset,
                    scale = scale,
                    depthFactor = depthFactor,
                    rotationYDeg = tangentRotY,
                    rotationXDeg = panelRotX,
                    alpha = alpha,
                    projectedHalfWidth = halfW,
                    projectedHalfHeight = halfH,
                )
            )
        }

        // Painter's order: draw farthest (smallest depthFactor) first, front-most last.
        results.sortBy { it.depthFactor }
        return results
    }

    /**
     * Hit-tests a touch point against projections (checking front-most panels first).
     * Returns the tapped page index, or -1 if no panel was hit.
     */
    @JvmStatic
    fun hitTestPanel(
        projectionsBackToFront: List<CarouselPanelProjection>,
        touchX: Float,
        touchY: Float,
    ): Int {
        for (i in projectionsBackToFront.indices.reversed()) {
            val p = projectionsBackToFront[i]
            if (p.alpha < 0.15f) continue
            val dx = abs(touchX - p.screenX)
            val dy = abs(touchY - p.screenY)
            if (dx <= p.projectedHalfWidth * 1.08f && dy <= p.projectedHalfHeight * 1.06f) {
                return p.pageIndex
            }
        }
        return -1
    }

    /**
     * Computes a smooth normalized fractional page position in [0, pageCount) for indicators.
     */
    @JvmStatic
    fun normalizedFractionalPage(carouselAngleRad: Float, pageCount: Int): Float {
        if (pageCount <= 1) return 0f
        val step = TWO_PI / pageCount
        val raw = carouselAngleRad / step
        val wrapped = raw - floor((raw / pageCount).toDouble()).toFloat() * pageCount
        return if (wrapped < 0f) wrapped + pageCount else wrapped % pageCount
    }
}
