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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Insettable
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.WorkspaceLayoutManager.ADD_PAGE_SCREEN_ID
import com.android.launcher3.util.VibratorWrapper
import com.neoapps.neolauncher.NeoLauncher
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Interactive SPB Shell 3D-style 3D Carousel overlay.
 *
 * Displays all home screen panels arranged along a tilted 3D circular ring with:
 * - Real-time 3D perspective projection (`Camera` + `Matrix`) and painter's Z-order sorting
 * - Live captured workspace page previews inside translucent SPB glass-bezel cards
 * - Signature SPB Shell 3D floor mirror reflections beneath each panel
 * - 360-degree touch spinning, inertia fling physics, magnetic snapping, and haptic detents
 * - Vertical drag camera pitch tilting + gyroscope parallax integration
 * - Smooth 3D fly-out / fly-in zoom transitions back to any selected home screen page
 */
@SuppressLint("ViewConstructor")
class SpbCarousel3DView(
    private val launcher: NeoLauncher,
) : AbstractFloatingView(launcher, null), Insettable {

    private data class PageItem(
        val workspaceIndex: Int,
        val screenId: Int,
        val snapshot: Bitmap?,
        val reflection: Bitmap?,
    )

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val touchSlop = ViewConfiguration.get(launcher).scaledTouchSlop.toFloat()

    private val pages = mutableListOf<PageItem>()
    private var projections: List<CarouselPanelProjection> = emptyList()

    private var openProgress = 0f
    private var carouselAngleRad = 0f
    private var angularVelocityRadPerSec = 0f
    private var lastFocusedPage = 0
    private var selectedTargetPage = 0

    // Interactive camera tilt (base SPB pitch + vertical drag + gyroscope).
    private var basePitchDeg = 18f
    private var dragPitchOffsetDeg = 0f
    private var gyroRollDeg = 0f
    private var gyroPitchDeg = 0f

    private var isAutoSpinning = false
    private var isClosing = false
    private var openAnimator: ValueAnimator? = null
    private var snapAnimator: ValueAnimator? = null
    private var lastFrameTimeMs = 0L
    private var physicsRunning = false

    // Touch state
    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDraggingCarousel = false
    private var pinchStartSpan = 0f
    private var isPinching = false

    private val systemInsets = Rect()

    // Drawing tools (reused per frame to avoid allocations)
    private val camera = Camera()
    private val matrix3D = Matrix()
    private val cardRect = RectF()
    private val reflectionRect = RectF()
    private val clipPath = Path()
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stageBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spotlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val reflectionPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private var lastStageW = 0
    private var lastStageH = 0

    private val rootContainer: FrameLayout
    private val stageCanvasView: CarouselStageView
    private val hudContainer: LinearLayout
    private val pageTitleView: TextView
    private val dotsContainer: LinearLayout
    private val setHomeButton: TextView
    private val autoSpinButton: TextView
    private val editHomeButton: TextView
    private val closeButton: TextView

    private val physicsRunnable = object : Runnable {
        override fun run() {
            if (!physicsRunning) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrameTimeMs).coerceIn(1L, 48L)) / 1000f
            lastFrameTimeMs = now

            var keepRunning = false

            if (isAutoSpinning && !isDraggingCarousel && !isClosing) {
                carouselAngleRad += AUTO_SPIN_RAD_PER_SEC * dt
                keepRunning = true
            } else if (abs(angularVelocityRadPerSec) > MIN_ANGULAR_VELOCITY && !isDraggingCarousel) {
                carouselAngleRad += angularVelocityRadPerSec * dt
                val decay = kotlin.math.exp((-FLING_DAMPING * dt).toDouble()).toFloat()
                angularVelocityRadPerSec *= decay
                keepRunning = true
            } else if (abs(angularVelocityRadPerSec) > 0f && !isDraggingCarousel) {
                angularVelocityRadPerSec = 0f
                snapToNearestPage()
            }

            if (!isDraggingCarousel && abs(dragPitchOffsetDeg) > 0.05f) {
                dragPitchOffsetDeg *= kotlin.math.exp((-8.5f * dt).toDouble()).toFloat()
                if (abs(dragPitchOffsetDeg) <= 0.05f) dragPitchOffsetDeg = 0f
                keepRunning = true
            }

            updateFocusedPageIfNeeded()
            stageCanvasView.invalidate()

            if (keepRunning) {
                postOnAnimation(this)
            } else {
                physicsRunning = false
            }
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        isFocusableInTouchMode = true

        rootContainer = FrameLayout(launcher).apply {
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipChildren = false
            clipToPadding = false
        }

        stageCanvasView = CarouselStageView(launcher).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootContainer.addView(stageCanvasView)

        // Bottom SPB 3D Carousel HUD
        hudContainer = LinearLayout(launcher).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
            setPadding(dp(16), dp(8), dp(16), dp(20))
        }

        pageTitleView = TextView(launcher).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = createPillDrawable(Color.argb(145, 22, 26, 36), Color.argb(70, 255, 255, 255))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        hudContainer.addView(pageTitleView)

        dotsContainer = LinearLayout(launcher).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
        hudContainer.addView(dotsContainer)

        val actionsRow = LinearLayout(launcher).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        setHomeButton = createHudChip(launcher.getString(R.string.carousel_3d_set_home)) {
            val pageItem = pages.getOrNull(lastFocusedPage) ?: return@createHudChip
            launcher.prefs.desktopDefaultPage.setValue(pageItem.workspaceIndex)
            launcher.updateSetHomeButtonState()
            updateHud()
            Toast.makeText(launcher, R.string.home_screen_set_toast, Toast.LENGTH_SHORT).show()
        }

        autoSpinButton = createHudChip(launcher.getString(R.string.carousel_3d_auto_spin)) {
            isAutoSpinning = !isAutoSpinning
            if (isAutoSpinning) {
                snapAnimator?.cancel()
                angularVelocityRadPerSec = 0f
                startPhysicsLoop()
            } else {
                snapToNearestPage()
            }
            updateAutoSpinChip()
        }

        editHomeButton = createHudChip(launcher.getString(R.string.edit_home_screen)) {
            val targetWorkspacePage = pages.getOrNull(lastFocusedPage)?.workspaceIndex
                ?: launcher.workspace.currentPage
            closeAndEnterEditMode(targetWorkspacePage)
        }

        closeButton = createHudChip(launcher.getString(R.string.carousel_3d_close)) {
            selectAndClose(lastFocusedPage)
        }

        actionsRow.addView(setHomeButton)
        actionsRow.addView(autoSpinButton)
        actionsRow.addView(editHomeButton)
        actionsRow.addView(closeButton)
        hudContainer.addView(actionsRow)

        rootContainer.addView(hudContainer)
        addView(rootContainer)
    }

    private fun createPillDrawable(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
    }

    private fun createHudChip(label: String, onClick: () -> Unit): TextView {
        return TextView(launcher).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(13), dp(8), dp(13), dp(8))
            background = createPillDrawable(Color.argb(155, 28, 34, 48), Color.argb(85, 255, 255, 255))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun updateAutoSpinChip() {
        val fill = if (isAutoSpinning) {
            Color.argb(215, 76, 138, 255)
        } else {
            Color.argb(155, 28, 34, 48)
        }
        val stroke = if (isAutoSpinning) {
            Color.argb(190, 180, 215, 255)
        } else {
            Color.argb(85, 255, 255, 255)
        }
        autoSpinButton.background = createPillDrawable(fill, stroke)
    }

    fun show() {
        if (mIsOpen) return
        val workspace = launcher.workspace ?: return
        captureWorkspacePages()
        if (pages.isEmpty()) return

        val currentWorkspacePage = workspace.currentPage
        val initialIndex = pages.indexOfFirst { it.workspaceIndex == currentWorkspacePage }
            .takeIf { it >= 0 } ?: 0
        lastFocusedPage = initialIndex
        selectedTargetPage = initialIndex
        carouselAngleRad = if (pages.size > 1) {
            initialIndex * ((2.0 * PI).toFloat() / pages.size)
        } else {
            0f
        }

        // Attach to DragLayer
        mIsOpen = true
        isClosing = false
        val dragLayer = launcher.dragLayer
        dragLayer.addView(
            this,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Hook live gyroscope tilt into the 3D carousel viewing angle
        launcher.tiltController.onTiltUpdated = { rollNorm, pitchNorm ->
            gyroRollDeg = rollNorm * 9.5f
            gyroPitchDeg = -pitchNorm * 7.0f
            if (mIsOpen) {
                stageCanvasView.invalidate()
            }
        }

        rebuildPageDots()
        updateHud()
        updateAutoSpinChip()
        animateOpen()
    }

    private fun captureWorkspacePages() {
        recycleBitmaps()
        pages.clear()
        val workspace = launcher.workspace ?: return
        val includeReflection = launcher.prefs.desktop3DCarouselReflection.getValue()

        val count = workspace.pageCount
        for (i in 0 until count) {
            val screenId = workspace.getScreenIdForPageIndex(i)
            if (screenId == ADD_PAGE_SCREEN_ID) continue
            val cellLayout = workspace.getPageAt(i) as? CellLayout ?: continue
            val snapshot = captureCellLayoutSnapshot(cellLayout)
            val reflection = if (includeReflection && snapshot != null) {
                createReflectionBitmap(snapshot)
            } else {
                null
            }
            pages.add(PageItem(i, screenId, snapshot, reflection))
        }
    }

    private fun captureCellLayoutSnapshot(cellLayout: CellLayout): Bitmap? {
        val w = cellLayout.width
        val h = cellLayout.height
        if (w <= 0 || h <= 0) return null

        // Downscale slightly so multi-page 3D rings stay super fast and memory-light (max ~540px wide).
        val targetScale = (540f / w).coerceIn(0.35f, 0.75f)
        val bw = (w * targetScale).roundToInt().coerceAtLeast(1)
        val bh = (h * targetScale).roundToInt().coerceAtLeast(1)

        // Temporarily reset any 3D scroll transform, off-screen visibility, and
        // shortcutsAndWidgets alpha (which Workspace sets to 0 for non-visible pages).
        val shortcutsContainer = cellLayout.shortcutsAndWidgets
        val prevVisibility = cellLayout.visibility
        val prevAlpha = cellLayout.alpha
        val prevRotX = cellLayout.rotationX
        val prevRotY = cellLayout.rotationY
        val prevRot = cellLayout.rotation
        val prevScaleX = cellLayout.scaleX
        val prevScaleY = cellLayout.scaleY
        val prevTx = cellLayout.translationX
        val prevTy = cellLayout.translationY
        val prevShade = cellLayout.get3DShadeProgress()
        val prevShortcutsVis = shortcutsContainer?.visibility ?: View.VISIBLE
        val prevShortcutsAlpha = shortcutsContainer?.alpha ?: 1f

        return try {
            cellLayout.visibility = View.VISIBLE
            cellLayout.alpha = 1f
            cellLayout.rotationX = 0f
            cellLayout.rotationY = 0f
            cellLayout.rotation = 0f
            cellLayout.scaleX = 1f
            cellLayout.scaleY = 1f
            cellLayout.translationX = 0f
            cellLayout.translationY = 0f
            cellLayout.set3DShadeProgress(0f)
            if (shortcutsContainer != null) {
                shortcutsContainer.visibility = View.VISIBLE
                shortcutsContainer.alpha = 1f
            }

            // Primary path: GPU HardwareRenderer + RenderNode handles Bitmap.Config.HARDWARE
            // bitmaps inside modern Android app icons and third-party AppWidgets cleanly.
            captureWithHardwareRenderer(cellLayout, bw, bh, targetScale)
                ?: captureWithPerChildSoftwareFallback(cellLayout, bw, bh, targetScale)
        } catch (_: Throwable) {
            null
        } finally {
            cellLayout.visibility = prevVisibility
            cellLayout.alpha = prevAlpha
            cellLayout.rotationX = prevRotX
            cellLayout.rotationY = prevRotY
            cellLayout.rotation = prevRot
            cellLayout.scaleX = prevScaleX
            cellLayout.scaleY = prevScaleY
            cellLayout.translationX = prevTx
            cellLayout.translationY = prevTy
            cellLayout.set3DShadeProgress(prevShade)
            if (shortcutsContainer != null) {
                shortcutsContainer.visibility = prevShortcutsVis
                shortcutsContainer.alpha = prevShortcutsAlpha
            }
        }
    }

    private fun captureWithHardwareRenderer(
        cellLayout: CellLayout,
        bw: Int,
        bh: Int,
        targetScale: Float,
    ): Bitmap? {
        val imageReader = ImageReader.newInstance(
            bw,
            bh,
            PixelFormat.RGBA_8888,
            1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or
                HardwareBuffer.USAGE_CPU_READ_OFTEN,
        )
        val renderer = HardwareRenderer()
        return try {
            val renderNode = RenderNode("SpbPageSnapshot").apply {
                setPosition(0, 0, bw, bh)
            }
            val recordingCanvas = renderNode.beginRecording(bw, bh)
            try {
                recordingCanvas.scale(targetScale, targetScale)
                cellLayout.draw(recordingCanvas)
            } finally {
                renderNode.endRecording()
            }
            renderer.setContentRoot(renderNode)
            renderer.setSurface(imageReader.surface)
            renderer.createRenderRequest()
                .setWaitForPresent(true)
                .syncAndDraw()

            val image = imageReader.acquireLatestImage() ?: return null
            try {
                val hwBuffer = image.hardwareBuffer
                if (hwBuffer != null) {
                    try {
                        val hwBitmap = Bitmap.wrapHardwareBuffer(
                            hwBuffer,
                            ColorSpace.get(ColorSpace.Named.SRGB),
                        )
                        if (hwBitmap != null) {
                            val softCopy = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap.recycle()
                            if (softCopy != null) return softCopy
                        }
                    } finally {
                        hwBuffer.close()
                    }
                }
                val plane = image.planes.firstOrNull() ?: return null
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                if (pixelStride <= 0) return null
                val rowPadding = rowStride - pixelStride * bw
                val paddedWidth = bw + rowPadding / pixelStride
                val temp = Bitmap.createBitmap(paddedWidth, bh, Bitmap.Config.ARGB_8888)
                plane.buffer.rewind()
                temp.copyPixelsFromBuffer(plane.buffer)
                if (paddedWidth == bw) {
                    temp
                } else {
                    val cropped = Bitmap.createBitmap(temp, 0, 0, bw, bh)
                    temp.recycle()
                    cropped
                }
            } finally {
                image.close()
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { renderer.destroy() }
            runCatching { imageReader.close() }
        }
    }

    /**
     * Resilient software fallback: draws each icon/widget child independently so
     * a single child holding a HARDWARE bitmap never blanks out the rest of the page.
     */
    private fun captureWithPerChildSoftwareFallback(
        cellLayout: CellLayout,
        bw: Int,
        bh: Int,
        targetScale: Float,
    ): Bitmap? {
        return try {
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(targetScale, targetScale)

            val container = cellLayout.shortcutsAndWidgets
            if (container != null) {
                canvas.save()
                canvas.translate(container.left.toFloat(), container.top.toFloat())
                for (idx in 0 until container.childCount) {
                    val child = container.getChildAt(idx) ?: continue
                    if (child.visibility != View.VISIBLE || child.alpha <= 0.01f) continue
                    val saveCount = canvas.save()
                    try {
                        canvas.translate(
                            child.left.toFloat() + child.translationX,
                            child.top.toFloat() + child.translationY,
                        )
                        child.draw(canvas)
                    } catch (_: Throwable) {
                        // Skip only the incompatible child (e.g. HARDWARE bitmap) instead of the whole page.
                    } finally {
                        canvas.restoreToCount(saveCount)
                    }
                }
                canvas.restore()
            } else {
                cellLayout.draw(canvas)
            }
            bitmap
        } catch (_: Throwable) {
            null
        }
    }

    private fun createReflectionBitmap(source: Bitmap): Bitmap? {
        val reflectionHeight = (source.height * 0.28f).roundToInt().coerceAtLeast(1)
        return try {
            val out = Bitmap.createBitmap(source.width, reflectionHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val flipMatrix = Matrix().apply {
                preScale(1f, -1f)
                postTranslate(0f, source.height.toFloat())
            }
            canvas.drawBitmap(source, flipMatrix, null)

            // Apply smooth vertical fade-out gradient mask
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, reflectionHeight.toFloat(),
                    Color.argb(125, 255, 255, 255),
                    Color.argb(0, 255, 255, 255),
                    Shader.TileMode.CLAMP
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawRect(0f, 0f, source.width.toFloat(), reflectionHeight.toFloat(), maskPaint)
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun animateOpen() {
        openAnimator?.cancel()
        val workspace = launcher.workspace
        val hotseat = launcher.hotseat
        val pageIndicator = workspace?.pageIndicator as? View

        openAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = OPEN_ANIM_DURATION_MS
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { anim ->
                openProgress = anim.animatedValue as Float
                val wsFade = (1f - openProgress * 1.4f).coerceIn(0f, 1f)
                workspace?.alpha = wsFade
                hotseat?.alpha = wsFade
                pageIndicator?.alpha = wsFade
                hudContainer.alpha = ((openProgress - 0.35f) / 0.65f).coerceIn(0f, 1f)
                hudContainer.translationY = (1f - openProgress) * dp(28)
                stageCanvasView.invalidate()
            }
            start()
        }
    }

    private fun selectAndClose(pageItemIndex: Int) {
        if (isClosing) return
        val clamped = pageItemIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        selectedTargetPage = clamped
        isAutoSpinning = false
        angularVelocityRadPerSec = 0f

        val targetAngle = SpbCarousel3DMath.shortestTargetAngle(
            carouselAngleRad,
            clamped,
            pages.size
        )
        val delta = abs(targetAngle - carouselAngleRad)
        if (delta > 0.04f) {
            snapAnimator?.cancel()
            snapAnimator = ValueAnimator.ofFloat(carouselAngleRad, targetAngle).apply {
                duration = (160L + (delta * 90f).toLong()).coerceIn(160L, 320L)
                interpolator = DecelerateInterpolator(1.8f)
                addUpdateListener { anim ->
                    carouselAngleRad = anim.animatedValue as Float
                    updateFocusedPageIfNeeded()
                    stageCanvasView.invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        close(true)
                    }
                })
                start()
            }
        } else {
            close(true)
        }
    }

    private fun closeAndEnterEditMode(targetWorkspaceIndex: Int) {
        selectedTargetPage = pages.indexOfFirst { it.workspaceIndex == targetWorkspaceIndex }
            .takeIf { it >= 0 } ?: lastFocusedPage
        close(true)
        postDelayed({
            launcher.stateManager.goToState(LauncherState.EDIT_MODE)
        }, CLOSE_ANIM_DURATION_MS / 2)
    }

    override fun handleClose(animate: Boolean) {
        if (isClosing) return
        isClosing = true
        isAutoSpinning = false
        physicsRunning = false
        removeCallbacks(physicsRunnable)
        snapAnimator?.cancel()
        openAnimator?.cancel()
        launcher.tiltController.onTiltUpdated = null

        val targetWorkspacePage = pages.getOrNull(selectedTargetPage)?.workspaceIndex
            ?: pages.getOrNull(lastFocusedPage)?.workspaceIndex
        val workspace = launcher.workspace
        val hotseat = launcher.hotseat
        val pageIndicator = workspace?.pageIndicator as? View

        if (targetWorkspacePage != null && workspace != null &&
            targetWorkspacePage in 0 until workspace.pageCount
        ) {
            workspace.snapToPageImmediately(targetWorkspacePage)
        }

        if (!animate) {
            finishCloseCleanup()
            return
        }

        openAnimator = ValueAnimator.ofFloat(openProgress, 0f).apply {
            duration = CLOSE_ANIM_DURATION_MS
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { anim ->
                openProgress = anim.animatedValue as Float
                val wsFade = (1f - openProgress * 1.15f).coerceIn(0f, 1f)
                workspace?.alpha = wsFade
                hotseat?.alpha = wsFade
                pageIndicator?.alpha = wsFade
                hudContainer.alpha = (openProgress * 1.5f - 0.5f).coerceIn(0f, 1f)
                hudContainer.translationY = (1f - openProgress) * dp(24)
                stageCanvasView.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finishCloseCleanup()
                }
            })
            start()
        }
    }

    private fun finishCloseCleanup() {
        val workspace = launcher.workspace
        workspace?.alpha = 1f
        launcher.hotseat?.alpha = 1f
        (workspace?.pageIndicator as? View)?.alpha = 1f
        workspace?.refresh3DEffects()

        recycleBitmaps()
        pages.clear()
        (parent as? ViewGroup)?.removeView(this)
    }

    private fun recycleBitmaps() {
        for (item in pages) {
            item.snapshot?.takeIf { !it.isRecycled }?.recycle()
            item.reflection?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    override fun isOfType(@FloatingViewType type: Int): Boolean {
        return (type and TYPE_SPB_CAROUSEL) != 0
    }

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        return false
    }

    override fun setInsets(insets: Rect) {
        systemInsets.set(insets)
        hudContainer.setPadding(
            dp(16) + insets.left,
            dp(8),
            dp(16) + insets.right,
            dp(18) + insets.bottom
        )
        stageCanvasView.invalidate()
    }

    private fun startPhysicsLoop() {
        if (!physicsRunning) {
            physicsRunning = true
            lastFrameTimeMs = SystemClock.uptimeMillis()
            postOnAnimation(physicsRunnable)
        }
    }

    private fun snapToNearestPage() {
        if (pages.size <= 1 || isClosing) return
        val nearest = SpbCarousel3DMath.nearestPageIndex(carouselAngleRad, pages.size)
        val targetAngle = SpbCarousel3DMath.shortestTargetAngle(carouselAngleRad, nearest, pages.size)
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(carouselAngleRad, targetAngle).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { anim ->
                carouselAngleRad = anim.animatedValue as Float
                updateFocusedPageIfNeeded()
                stageCanvasView.invalidate()
            }
            start()
        }
    }

    private fun updateFocusedPageIfNeeded() {
        if (pages.isEmpty()) return
        val focused = SpbCarousel3DMath.nearestPageIndex(carouselAngleRad, pages.size)
        if (focused != lastFocusedPage) {
            lastFocusedPage = focused
            selectedTargetPage = focused
            updateHud()
            try {
                VibratorWrapper.INSTANCE.get(launcher).vibrate(VibratorWrapper.EFFECT_CLICK)
            } catch (_: Throwable) {
                // Ignore vibration failure on devices without vibrator permission/hardware
            }
        }
    }

    private fun rebuildPageDots() {
        dotsContainer.removeAllViews()
        val count = pages.size
        for (i in 0 until count) {
            val dot = View(launcher).apply {
                layoutParams = LayoutParams(dp(8), dp(8)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                setOnClickListener {
                    isAutoSpinning = false
                    updateAutoSpinChip()
                    val targetAngle = SpbCarousel3DMath.shortestTargetAngle(carouselAngleRad, i, pages.size)
                    snapAnimator?.cancel()
                    snapAnimator = ValueAnimator.ofFloat(carouselAngleRad, targetAngle).apply {
                        duration = 260L
                        interpolator = DecelerateInterpolator(2f)
                        addUpdateListener { anim ->
                            carouselAngleRad = anim.animatedValue as Float
                            updateFocusedPageIfNeeded()
                            stageCanvasView.invalidate()
                        }
                        start()
                    }
                }
            }
            dotsContainer.addView(dot)
        }
    }

    private fun updateHud() {
        val count = pages.size
        if (count == 0) return
        val focusedItem = pages.getOrNull(lastFocusedPage) ?: return
        val defaultPage = launcher.prefs.desktopDefaultPage.getValue()
        val isHome = focusedItem.workspaceIndex == defaultPage

        pageTitleView.text = if (isHome) {
            launcher.getString(R.string.carousel_3d_page_home_label, lastFocusedPage + 1, count)
        } else {
            launcher.getString(R.string.carousel_3d_page_label, lastFocusedPage + 1, count)
        }

        setHomeButton.visibility = if (isHome) View.GONE else View.VISIBLE

        for (i in 0 until dotsContainer.childCount) {
            val dot = dotsContainer.getChildAt(i)
            val isActive = i == lastFocusedPage
            val lp = dot.layoutParams as LayoutParams
            lp.width = if (isActive) dp(20) else dp(7)
            lp.height = dp(7)
            dot.layoutParams = lp
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(
                    if (isActive) Color.WHITE else Color.argb(115, 255, 255, 255)
                )
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    /**
     * Dedicated 3D rendering and gesture surface for the SPB Carousel ring.
     */
    private inner class CarouselStageView(context: Context) : View(context) {

        init {
            setWillNotDraw(false)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isClosing) return true

            val action = event.actionMasked
            if (event.pointerCount >= 2) {
                val span = hypot(
                    event.getX(0) - event.getX(1),
                    event.getY(0) - event.getY(1)
                )
                if (!isPinching) {
                    isPinching = true
                    pinchStartSpan = span
                } else if (pinchStartSpan > 0f && span / pinchStartSpan >= 1.18f) {
                    // Pinch-out zooms back into the centered home screen!
                    isPinching = false
                    selectAndClose(lastFocusedPage)
                    return true
                }
                return true
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                isPinching = false
                return true
            }

            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    angularVelocityRadPerSec = 0f
                    if (isAutoSpinning) {
                        isAutoSpinning = false
                        updateAutoSpinChip()
                    }
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    downX = event.x
                    downY = event.y
                    lastTouchX = event.x
                    lastTouchY = event.y
                    isDraggingCarousel = false
                    isPinching = false
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y

                    if (!isDraggingCarousel) {
                        val totalDist = hypot(event.x - downX, event.y - downY)
                        if (totalDist > touchSlop) {
                            isDraggingCarousel = true
                        }
                    }

                    if (isDraggingCarousel && width > 0) {
                        // Dragging finger right-to-left spins carousel forward (+angle).
                        val radiansPerPx = (PI.toFloat() * 1.15f) / width
                        carouselAngleRad -= dx * radiansPerPx

                        // Subtle vertical drag tilts the 3D carousel ring pitch.
                        dragPitchOffsetDeg = (dragPitchOffsetDeg + dy * 0.055f).coerceIn(-12f, 16f)

                        updateFocusedPageIfNeeded()
                        invalidate()
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null

                    val wasDragging = isDraggingCarousel
                    isDraggingCarousel = false

                    if (!wasDragging && action == MotionEvent.ACTION_UP) {
                        handleTap(event.x, event.y)
                    } else if (width > 0) {
                        val radiansPerPx = (PI.toFloat() * 1.15f) / width
                        angularVelocityRadPerSec = (-vx * radiansPerPx).coerceIn(-MAX_FLING_RAD_PER_SEC, MAX_FLING_RAD_PER_SEC)
                        if (abs(angularVelocityRadPerSec) > MIN_ANGULAR_VELOCITY || abs(dragPitchOffsetDeg) > 0.1f) {
                            startPhysicsLoop()
                        } else {
                            snapToNearestPage()
                        }
                    }
                    return true
                }
            }
            return true
        }

        private fun handleTap(x: Float, y: Float) {
            val tappedIndex = SpbCarousel3DMath.hitTestPanel(projections, x, y)
            if (tappedIndex >= 0) {
                selectAndClose(tappedIndex)
            } else {
                // Tapping empty stage backdrop zooms back into the current front page.
                selectAndClose(lastFocusedPage)
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f || pages.isEmpty()) return

            ensureStageShaders(w, h)

            // 1. Ambient SPB Shell 3D stage scrim + subtle radial spotlight
            stageBgPaint.alpha = (210 * openProgress).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, h, stageBgPaint)

            spotlightPaint.alpha = (165 * openProgress).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, h, spotlightPaint)

            // 2. Compute 3D carousel ring projections sorted back-to-front
            val workspace = launcher.workspace
            val panelBaseW = (workspace?.width?.toFloat()?.takeIf { it > 0f } ?: w)
            val panelBaseH = (workspace?.height?.toFloat()?.takeIf { it > 0f } ?: h)
            val intensity = launcher.prefs.desktop3DIntensity.getValue().coerceIn(0.3f, 1.5f)
            val effectivePitch = (basePitchDeg + dragPitchOffsetDeg + gyroPitchDeg).coerceIn(6f, 36f)
            val centerX = w * 0.5f
            val centerY = (h - systemInsets.bottom - dp(72)) * 0.48f + systemInsets.top * 0.35f

            projections = SpbCarousel3DMath.projectPanels(
                pageCount = pages.size,
                carouselAngleRad = carouselAngleRad,
                openProgress = openProgress,
                centerX = centerX,
                centerY = centerY,
                panelBaseWidth = panelBaseW,
                panelBaseHeight = panelBaseH,
                pitchDeg = effectivePitch,
                rollTiltDeg = gyroRollDeg,
                intensity = intensity,
            )

            val showReflection = launcher.prefs.desktop3DCarouselReflection.getValue()
            val defaultPage = launcher.prefs.desktopDefaultPage.getValue()
            val cornerRadius = dp(22).toFloat() * openProgress

            // 3. Draw each panel in painter's order (rear -> front)
            for (proj in projections) {
                if (proj.alpha <= 0.01f) continue
                val pageItem = pages.getOrNull(proj.pageIndex) ?: continue
                drawProjectedPanel(
                    canvas = canvas,
                    proj = proj,
                    item = pageItem,
                    panelBaseW = panelBaseW,
                    panelBaseH = panelBaseH,
                    cornerRadius = cornerRadius,
                    showReflection = showReflection,
                    isDefaultHome = pageItem.workspaceIndex == defaultPage,
                )
            }
        }

        private fun ensureStageShaders(w: Float, h: Float) {
            if (lastStageW == w.toInt() && lastStageH == h.toInt()) return
            lastStageW = w.toInt()
            lastStageH = h.toInt()

            stageBgPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.rgb(8, 12, 22),
                    Color.rgb(12, 18, 32),
                    Color.rgb(5, 8, 16)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )

            spotlightPaint.shader = RadialGradient(
                w * 0.5f,
                h * 0.46f,
                maxOf(w, h) * 0.62f,
                intArrayOf(
                    Color.argb(120, 96, 152, 255),
                    Color.argb(40, 62, 108, 210),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        private fun drawProjectedPanel(
            canvas: Canvas,
            proj: CarouselPanelProjection,
            item: PageItem,
            panelBaseW: Float,
            panelBaseH: Float,
            cornerRadius: Float,
            showReflection: Boolean,
            isDefaultHome: Boolean,
        ) {
            val halfW = panelBaseW * 0.5f
            val halfH = panelBaseH * 0.5f

            canvas.save()

            // Build true 3D perspective camera transform around panel center.
            camera.save()
            camera.setLocation(0f, 0f, -14f)
            camera.rotateX(proj.rotationXDeg)
            camera.rotateY(proj.rotationYDeg)
            camera.getMatrix(matrix3D)
            camera.restore()

            matrix3D.preScale(proj.scale, proj.scale)
            matrix3D.postTranslate(proj.screenX, proj.screenY)
            canvas.concat(matrix3D)

            // Draw SPB Shell 3D floor mirror reflection underneath the panel
            if (showReflection && openProgress > 0.15f && item.reflection != null && !item.reflection.isRecycled) {
                val reflHeight = panelBaseH * 0.27f
                val gap = dp(8).toFloat()
                reflectionRect.set(-halfW, halfH + gap, halfW, halfH + gap + reflHeight)
                reflectionPaint.alpha = (proj.alpha * openProgress * 155f).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(item.reflection, null, reflectionRect, reflectionPaint)
            }

            // Panel card bounds centered at (0, 0)
            cardRect.set(-halfW, -halfH, halfW, halfH)
            clipPath.reset()
            clipPath.addRoundRect(cardRect, cornerRadius, cornerRadius, Path.Direction.CW)

            // Glass card backing
            val cardAlpha = (proj.alpha * (145f * openProgress)).roundToInt().coerceIn(0, 255)
            cardBgPaint.color = Color.argb(cardAlpha, 24, 30, 44)
            canvas.drawPath(clipPath, cardBgPaint)

            // Clipped live workspace page bitmap
            canvas.save()
            canvas.clipPath(clipPath)
            val bmp = item.snapshot
            if (bmp != null && !bmp.isRecycled) {
                panelPaint.alpha = (proj.alpha * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, cardRect, panelPaint)
            }

            // Subtle directional depth shadow on angled rear panels + specular top sheen
            val dimAmount = ((1f - proj.depthFactor) * 0.45f * openProgress).coerceIn(0f, 0.5f)
            if (dimAmount > 0.01f) {
                sheenPaint.color = Color.argb((dimAmount * 255f).roundToInt(), 0, 4, 14)
                canvas.drawRect(cardRect, sheenPaint)
            }

            // Glossy top-edge reflection highlight (SPB Shell 3D glass signature)
            val sheenAlpha = (proj.alpha * openProgress * (32f + 26f * proj.depthFactor)).roundToInt()
            if (sheenAlpha > 2) {
                sheenPaint.color = Color.argb(sheenAlpha, 255, 255, 255)
                canvas.drawRect(-halfW, -halfH, halfW, -halfH + panelBaseH * 0.09f, sheenPaint)
            }
            canvas.restore()

            // Luminous SPB glass rim border (accented on the front-most panel)
            if (openProgress > 0.05f) {
                val isFront = proj.pageIndex == lastFocusedPage
                borderPaint.strokeWidth = (if (isFront) dp(3) else dp(1)).toFloat() / proj.scale.coerceAtLeast(0.4f)
                borderPaint.color = if (isFront) {
                    Color.argb((proj.alpha * openProgress * 225f).roundToInt(), 150, 200, 255)
                } else {
                    Color.argb((proj.alpha * openProgress * 105f).roundToInt(), 210, 225, 255)
                }
                canvas.drawPath(clipPath, borderPaint)
            }

            // Small floating page number badge at top of each panel in carousel view
            if (openProgress > 0.45f) {
                val badgeFade = ((openProgress - 0.45f) / 0.55f).coerceIn(0f, 1f) * proj.alpha
                val badgeRadius = dp(18).toFloat()
                val badgeCy = -halfH + dp(28)
                badgeBgPaint.color = if (isDefaultHome) {
                    Color.argb((badgeFade * 215f).roundToInt(), 76, 138, 255)
                } else {
                    Color.argb((badgeFade * 170f).roundToInt(), 18, 24, 36)
                }
                canvas.drawCircle(0f, badgeCy, badgeRadius, badgeBgPaint)
                badgeTextPaint.alpha = (badgeFade * 255f).roundToInt().coerceIn(0, 255)
                badgeTextPaint.textSize = dp(13).toFloat()
                val label = if (isDefaultHome) "★ ${proj.pageIndex + 1}" else "${proj.pageIndex + 1}"
                val baseline = badgeCy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) * 0.5f
                canvas.drawText(label, 0f, baseline, badgeTextPaint)
            }

            canvas.restore()
        }
    }

    companion object {
        private const val OPEN_ANIM_DURATION_MS = 340L
        private const val CLOSE_ANIM_DURATION_MS = 270L
        private const val AUTO_SPIN_RAD_PER_SEC = 0.72f
        private const val FLING_DAMPING = 3.2f
        private const val MIN_ANGULAR_VELOCITY = 0.08f
        private const val MAX_FLING_RAD_PER_SEC = 10.5f

        @JvmStatic
        fun show(launcher: NeoLauncher): SpbCarousel3DView? {
            if (hasOpenView(launcher, TYPE_SPB_CAROUSEL)) {
                return getOpenView(launcher, TYPE_SPB_CAROUSEL)
            }
            // Close any other floating popups cleanly before launching the 3D carousel.
            closeAllOpenViews(launcher, false)
            if (!launcher.isInState(LauncherState.NORMAL)) {
                launcher.stateManager.goToState(LauncherState.NORMAL, false)
            }
            return SpbCarousel3DView(launcher).also { it.show() }
        }
    }
}
