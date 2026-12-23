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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class Spb3DEffectsTest {

    @Test
    fun allEffectsAreIdentityAtCenter() {
        val width = 1080f
        val height = 2200f
        for (effect in Workspace3DEffect.entries) {
            val t = Workspace3DTransformer.computeTransform(effect, 0f, width, height, 1f)
            assertEquals("rotationX at center for $effect", 0f, t.rotationX, 0.001f)
            assertEquals("rotationY at center for $effect", 0f, t.rotationY, 0.001f)
            assertEquals("rotationZ at center for $effect", 0f, t.rotationZ, 0.001f)
            assertEquals("scaleX at center for $effect", 1f, t.scaleX, 0.001f)
            assertEquals("scaleY at center for $effect", 1f, t.scaleY, 0.001f)
            assertEquals("alpha at center for $effect", 1f, t.alpha, 0.001f)
            assertEquals("shadeProgress at center for $effect", 0f, t.shadeProgress, 0.001f)
        }
    }

    @Test
    fun spbCarouselAppliesCurved3DRotationAndDepth() {
        val leftPage = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.SPB_CAROUSEL, 0.5f, 1080f, 2200f, 1.0f
        )
        val rightPage = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.SPB_CAROUSEL, -0.5f, 1080f, 2200f, 1.0f
        )

        assertTrue("left page rotates negatively around Y", leftPage.rotationY < -10f)
        assertTrue("right page rotates positively around Y", rightPage.rotationY > 10f)
        assertEquals(leftPage.rotationX, rightPage.rotationX, 0.001f)
        assertTrue("pages pitch slightly in 3D", leftPage.rotationX > 0f)
        assertTrue("pages pull back smoothly in scale", leftPage.scaleX < 1f && leftPage.scaleX > 0.7f)
        assertTrue("shade signs oppose for left vs right", leftPage.shadeProgress > 0f && rightPage.shadeProgress < 0f)
    }

    @Test
    fun cubeOutsideAndInsideHaveOppositeRotationSigns() {
        val out = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.CUBE_OUTSIDE, 0.5f, 1080f, 2200f, 1.0f
        )
        val inside = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.CUBE_INSIDE, 0.5f, 1080f, 2200f, 1.0f
        )

        assertEquals(1080f, out.pivotX, 0.001f)
        assertEquals(1080f, inside.pivotX, 0.001f)
        assertTrue(out.rotationY < 0f)
        assertTrue(inside.rotationY > 0f)
    }

    @Test
    fun intensityScalesRotationAndClampsBounds() {
        val subtle = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.SPB_CAROUSEL, 0.5f, 1080f, 2200f, 0.3f
        )
        val strong = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.SPB_CAROUSEL, 0.5f, 1080f, 2200f, 1.5f
        )
        val overMax = Workspace3DTransformer.computeTransform(
            Workspace3DEffect.SPB_CAROUSEL, 0.5f, 1080f, 2200f, 9.0f
        )

        assertTrue(abs(strong.rotationY) > abs(subtle.rotationY))
        assertEquals(strong.rotationY, overMax.rotationY, 0.001f)
    }

    @Test
    fun carouselRingProjectsAndSortsBackToFront() {
        val projections = SpbCarousel3DMath.projectPanels(
            pageCount = 5,
            carouselAngleRad = 0f,
            openProgress = 1f,
            centerX = 540f,
            centerY = 1000f,
            panelBaseWidth = 1080f,
            panelBaseHeight = 2000f,
        )

        assertEquals(5, projections.size)
        for (i in 1 until projections.size) {
            assertTrue(
                "Projections must be sorted back-to-front by depthFactor",
                projections[i].depthFactor >= projections[i - 1].depthFactor
            )
        }
        val front = projections.last()
        assertEquals(0, front.pageIndex)
        assertEquals(1f, front.depthFactor, 0.001f)
        assertTrue("Front panel is largest", front.scale > projections.first().scale)
    }

    @Test
    fun carouselShortestAngleWrapsAcrossZeroBoundary() {
        val pageCount = 5
        val step = (2.0 * PI / pageCount).toFloat()
        // At page 0 (angle 0), jumping to page 4 should rotate backward by -step, not forward by +4*step
        val target = SpbCarousel3DMath.shortestTargetAngle(0f, 4, pageCount)
        assertEquals(-step, target, 0.001f)
        assertEquals(4, SpbCarousel3DMath.nearestPageIndex(target, pageCount))
    }

    @Test
    fun carouselHitTestSelectsFrontMostPanel() {
        val projections = SpbCarousel3DMath.projectPanels(
            pageCount = 4,
            carouselAngleRad = 0f,
            openProgress = 1f,
            centerX = 540f,
            centerY = 1000f,
            panelBaseWidth = 1080f,
            panelBaseHeight = 2000f,
        )
        val front = projections.last()
        val hit = SpbCarousel3DMath.hitTestPanel(projections, front.screenX, front.screenY)
        assertEquals(front.pageIndex, hit)
    }
}
