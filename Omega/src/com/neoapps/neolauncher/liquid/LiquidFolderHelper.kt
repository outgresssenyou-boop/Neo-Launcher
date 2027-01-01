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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.Toast
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.Folder
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.FolderInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Rendering and workspace-resizing helper for Neo Launcher's Liquid Glass folders:
 * - Compact `1×1` folders rendered as AGSL Liquid Glass rounded tiles when enabled.
 * - Large `2×2` and `3×3` folders rendered as full-span Liquid Glass plates containing a crisp
 *   2×2 grid of up to 4 large icons (each sitting inside its own AGSL convex water-droplet chip),
 *   while holding 4+ shortcuts natively and expanding into the standard [Folder] popup on tap.
 * - Expanded [Folder] popup window rendered on a matching AGSL Liquid Glass plate.
 */
object LiquidFolderHelper {

    /**
     * Per-FolderIcon rendering cache (painters + cached 4 preview icon drawables) to guarantee
     * zero allocations inside `dispatchDraw`.
     */
    class FolderDrawCache {
        val platePainter = LiquidGlassSurfacePainter(LiquidGlassSurfacePainter.Mode.PLATE)
        val chipPainters = Array(4) {
            LiquidGlassSurfacePainter(LiquidGlassSurfacePainter.Mode.CHIP)
        }
        val loc = IntArray(2)
        val fallbackRect = RectF()
        val fallbackFill = Paint(Paint.ANTI_ALIAS_FLAG)
        val fallbackBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val cachedIds = IntArray(4) { -1 }
        private val cachedIcons = arrayOfNulls<Drawable>(4)
        private var cachedMonoFlag = false

        fun drawableForSlot(context: Context, slot: Int, item: ItemInfo): Drawable? {
            if (slot !in 0..3) return null
            val monoNow = LiquidGlassConfig.isLiquidMonoIconsEnabled()
            if (cachedMonoFlag != monoNow) {
                cachedIds.fill(-1)
                cachedIcons.fill(null)
                cachedMonoFlag = monoNow
            }
            val iconItem = item as? ItemInfoWithIcon ?: return null
            val key = iconItem.id * 31 + System.identityHashCode(iconItem.bitmap.icon)
            if (cachedIds[slot] == key && cachedIcons[slot] != null) {
                return cachedIcons[slot]
            }
            val created = runCatching { iconItem.newIcon(context) }.getOrNull()
            cachedIds[slot] = key
            cachedIcons[slot] = created
            return created
        }

        fun clearIcons() {
            cachedIds.fill(-1)
            cachedIcons.fill(null)
        }
    }

    /**
     * Computes the centered 1:1 square plate rect inside a big folder's cell bounds so
     * portrait launcher grids (where cellHeight > cellWidth) never stretch folders vertically.
     */
    @JvmStatic
    fun computeBigFolderPlateRect(
        widthPx: Float,
        heightPx: Float,
        density: Float,
        outRect: RectF,
    ) {
        val outerInset = 5f * density
        val availW = (widthPx - outerInset * 2f).coerceAtLeast(16f)
        val availH = (heightPx - outerInset * 2f).coerceAtLeast(16f)
        val side = min(availW, availH)
        val left = (widthPx - side) * 0.5f
        val top = (heightPx - side) * 0.5f
        outRect.set(left, top, left + side, top + side)
    }

    /**
     * Draws a full-span `2×2` or `3×2` (or legacy `3×3`) folder on the Workspace as a balanced
     * 1:1 square plate:
     * - Outer AGSL Liquid Glass plate (or sleek dark translucent glass if Liquid Folders is OFF)
     * - Tightly spaced 2×2 grid of up to 4 large icons (each wrapped in its own AGSL water-droplet
     *   chip when Liquid Folders is ON)
     */
    @JvmStatic
    fun drawBigFolder(
        canvas: Canvas,
        folderIcon: FolderIcon,
        info: FolderInfo,
        labelReservePx: Int,
        cache: FolderDrawCache,
    ) {
        val w = folderIcon.width.toFloat()
        val h = (folderIcon.height - labelReservePx).toFloat()
        if (w <= 4f || h <= 4f) return

        val density = folderIcon.resources.displayMetrics.density.coerceAtLeast(1f)
        computeBigFolderPlateRect(w, h, density, cache.fallbackRect)
        val plateLeft = cache.fallbackRect.left
        val plateTop = cache.fallbackRect.top
        val plateSide = cache.fallbackRect.width()
        val plateCorner = (plateSide * 0.24f).coerceIn(18f * density, 38f * density)

        folderIcon.getLocationInWindow(cache.loc)
        val winX = cache.loc[0].toFloat()
        val winY = cache.loc[1].toFloat()
        val liquidOn = LiquidGlassConfig.isLiquidFoldersEnabled()
        val opacity = LiquidGlassConfig.getGlassOpacity()

        if (liquidOn) {
            cache.platePainter.draw(
                canvas = canvas,
                left = plateLeft,
                top = plateTop,
                width = plateSide,
                height = plateSide,
                cornerRadiusPx = plateCorner,
                windowOriginX = winX + plateLeft,
                windowOriginY = winY + plateTop,
                opacity = opacity,
                tintColor = 0xFF161D2B.toInt(),
            )
        } else {
            drawNeutralGlassBox(canvas, plateLeft, plateTop, plateSide, plateSide, plateCorner, density, cache)
        }

        // Tightly balanced 2×2 square grid inside the 1:1 square outer plate showing up to 4 items.
        val innerPad = plateSide * 0.092f
        val slotGap = plateSide * 0.068f
        val chipSize = ((plateSide - innerPad * 2f - slotGap) * 0.5f).coerceAtLeast(12f)
        val chipCorner = chipSize * 0.29f

        val contents = info.getContents()
        val visibleCount = min(4, contents.size)
        val context = folderIcon.context

        for (slot in 0 until visibleCount) {
            val row = slot / 2
            val col = slot % 2
            val chipLeft = plateLeft + innerPad + col * (chipSize + slotGap)
            val chipTop = plateTop + innerPad + row * (chipSize + slotGap)

            if (liquidOn) {
                cache.chipPainters[slot].draw(
                    canvas = canvas,
                    left = chipLeft,
                    top = chipTop,
                    width = chipSize,
                    height = chipSize,
                    cornerRadiusPx = chipCorner,
                    windowOriginX = winX + chipLeft,
                    windowOriginY = winY + chipTop,
                    opacity = opacity,
                    tintColor = 0xFF1A2230.toInt(),
                )
            } else {
                drawNeutralChip(canvas, chipLeft, chipTop, chipSize, chipCorner, density, cache)
            }

            val iconDrawable = cache.drawableForSlot(context, slot, contents[slot])
            if (iconDrawable != null) {
                val iconPad = (chipSize * (if (liquidOn) 0.13f else 0.10f)).roundToInt()
                val il = (chipLeft + iconPad).roundToInt()
                val it = (chipTop + iconPad).roundToInt()
                val ir = (chipLeft + chipSize - iconPad).roundToInt()
                val ib = (chipTop + chipSize - iconPad).roundToInt()
                if (ir > il && ib > it) {
                    iconDrawable.setBounds(il, it, ir, ib)
                    iconDrawable.draw(canvas)
                }
            }
        }
    }

    /**
     * Draws a standard `1×1` folder background as an AGSL Liquid Glass rounded square.
     */
    @JvmStatic
    fun drawCompactLiquidFolderBackground(
        canvas: Canvas,
        folderIcon: FolderIcon,
        offsetX: Float,
        offsetY: Float,
        sizePx: Float,
        cache: FolderDrawCache,
    ) {
        if (sizePx <= 2f) return
        folderIcon.getLocationInWindow(cache.loc)
        cache.platePainter.draw(
            canvas = canvas,
            left = offsetX,
            top = offsetY,
            width = sizePx,
            height = sizePx,
            cornerRadiusPx = sizePx * 0.27f,
            windowOriginX = cache.loc[0] + offsetX,
            windowOriginY = cache.loc[1] + offsetY,
            opacity = LiquidGlassConfig.getGlassOpacity(),
            tintColor = 0xFF161D2B.toInt(),
        )
    }

    /**
     * Draws the expanded [Folder] popup window background using AGSL Liquid Glass.
     */
    @JvmStatic
    fun drawExpandedFolderBackground(
        canvas: Canvas,
        folderView: Folder,
        painter: LiquidGlassSurfacePainter,
        loc: IntArray,
        baseCornerRadius: Float,
    ) {
        val w = folderView.width.toFloat()
        val h = folderView.height.toFloat()
        if (w <= 2f || h <= 2f) return
        val density = folderView.resources.displayMetrics.density.coerceAtLeast(1f)
        val radius = maxOf(baseCornerRadius, 26f * density)
        folderView.getLocationInWindow(loc)
        painter.draw(
            canvas = canvas,
            left = 0f,
            top = 0f,
            width = w,
            height = h,
            cornerRadiusPx = radius,
            windowOriginX = loc[0].toFloat(),
            windowOriginY = loc[1].toFloat(),
            opacity = LiquidGlassConfig.getGlassOpacity().coerceAtLeast(0.75f),
            tintColor = 0xFF141A26.toInt(),
        )
    }

    private fun drawNeutralGlassBox(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        cornerRadius: Float,
        density: Float,
        cache: FolderDrawCache,
    ) {
        cache.fallbackRect.set(left, top, left + width, top + height)
        cache.fallbackFill.shader = LinearGradient(
            left,
            top,
            left,
            top + height,
            intArrayOf(
                Color.argb(138, 28, 34, 46),
                Color.argb(156, 18, 22, 32),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(cache.fallbackRect, cornerRadius, cornerRadius, cache.fallbackFill)
        cache.fallbackBorder.shader = null
        cache.fallbackBorder.strokeWidth = 1.2f * density
        cache.fallbackBorder.color = Color.argb(90, 255, 255, 255)
        canvas.drawRoundRect(cache.fallbackRect, cornerRadius, cornerRadius, cache.fallbackBorder)
    }

    private fun drawNeutralChip(
        canvas: Canvas,
        left: Float,
        top: Float,
        size: Float,
        cornerRadius: Float,
        density: Float,
        cache: FolderDrawCache,
    ) {
        cache.fallbackRect.set(left, top, left + size, top + size)
        cache.fallbackFill.shader = null
        cache.fallbackFill.color = Color.argb(40, 255, 255, 255)
        canvas.drawRoundRect(cache.fallbackRect, cornerRadius, cornerRadius, cache.fallbackFill)
        cache.fallbackBorder.shader = null
        cache.fallbackBorder.strokeWidth = 0.8f * density
        cache.fallbackBorder.color = Color.argb(68, 255, 255, 255)
        canvas.drawRoundRect(cache.fallbackRect, cornerRadius, cornerRadius, cache.fallbackBorder)
    }

    /**
     * Safely resizes a desktop folder to [targetSpanX] × [targetSpanY] (`1×1`, `2×2`, or `3×3`).
     * Automatically finds the nearest vacant space on the folder's current workspace page if its
     * current cell cannot expand in place, persists to SQLite, and updates layout immediately.
     */
    @JvmStatic
    fun resizeFolderOnWorkspace(
        launcher: Launcher,
        folderInfo: FolderInfo,
        targetSpanX: Int,
        targetSpanY: Int,
    ): Boolean {
        if (folderInfo.container != LauncherSettings.Favorites.CONTAINER_DESKTOP) {
            Toast.makeText(launcher, R.string.liquid_folder_desktop_only, Toast.LENGTH_SHORT).show()
            return false
        }
        val workspace = launcher.workspace ?: return false
        val cellLayout: CellLayout = workspace.getScreenWithId(folderInfo.screenId) ?: return false
        val maxSpanX = cellLayout.countX.coerceAtLeast(1)
        val maxSpanY = cellLayout.countY.coerceAtLeast(1)
        val spanX = targetSpanX.coerceIn(1, maxSpanX)
        val spanY = targetSpanY.coerceIn(1, maxSpanY)
        if (folderInfo.spanX == spanX && folderInfo.spanY == spanY) return true

        val folderIcon = findFolderIconView(cellLayout, folderInfo) ?: return false
        val lp = folderIcon.layoutParams as? CellLayoutLayoutParams ?: return false

        // Temporarily free the folder's existing cells while searching for space.
        cellLayout.markCellsAsUnoccupiedForView(folderIcon)

        val candX = folderInfo.cellX.coerceIn(0, (maxSpanX - spanX).coerceAtLeast(0))
        val candY = folderInfo.cellY.coerceIn(0, (maxSpanY - spanY).coerceAtLeast(0))
        var targetX = -1
        var targetY = -1
        if (cellLayout.isRegionVacant(candX, candY, spanX, spanY)) {
            targetX = candX
            targetY = candY
        } else {
            val found = IntArray(2)
            if (cellLayout.findCellForSpan(found, spanX, spanY)) {
                targetX = found[0]
                targetY = found[1]
            }
        }

        if (targetX < 0 || targetY < 0) {
            cellLayout.markCellsAsOccupiedForView(folderIcon)
            Toast.makeText(launcher, R.string.liquid_folder_no_space, Toast.LENGTH_SHORT).show()
            return false
        }

        folderInfo.cellX = targetX
        folderInfo.cellY = targetY
        folderInfo.spanX = spanX
        folderInfo.spanY = spanY

        lp.setCellX(targetX)
        lp.setCellY(targetY)
        lp.cellHSpan = spanX
        lp.cellVSpan = spanY
        lp.isLockedToGrid = true

        cellLayout.markCellsAsOccupiedForView(folderIcon)
        launcher.modelWriter.updateItemInDatabase(folderInfo)

        folderIcon.onBigFolderSpanChanged()
        folderIcon.requestLayout()
        cellLayout.requestLayout()
        folderIcon.invalidate()
        return true
    }

    /** Cycles folder size on long-press shortcut: 1×1 → 2×2 → 3×2 → 1×1. */
    @JvmStatic
    fun nextCycledFolderSpan(currentSpanX: Int, currentSpanY: Int): Pair<Int, Int> = when {
        currentSpanX <= 1 && currentSpanY <= 1 -> 2 to 2
        currentSpanX == 2 && currentSpanY == 2 -> 3 to 2
        else -> 1 to 1
    }

    private fun findFolderIconView(cellLayout: CellLayout, info: FolderInfo): FolderIcon? {
        val container = cellLayout.shortcutsAndWidgets ?: return null
        for (i in 0 until container.childCount) {
            val child: View = container.getChildAt(i)
            if (child is FolderIcon) {
                val tagInfo = child.tag as? FolderInfo
                if (tagInfo === info || (tagInfo != null && tagInfo.id == info.id)) {
                    return child
                }
            }
        }
        return null
    }
}
