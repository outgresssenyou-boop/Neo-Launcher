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

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Computes a power-of-two [BitmapFactory.Options.inSampleSize] so decoded wallpaper photos fit
 * safely within [maxDim] on their longest edge.
 */
internal fun computeLiquidWallpaperSampleSize(srcW: Int, srcH: Int, maxDim: Int = 2400): Int {
    if (srcW <= 0 || srcH <= 0 || maxDim <= 0) return 1
    var sample = 1
    val longest = max(srcW, srcH)
    while (longest / (sample * 2) >= maxDim) {
        sample *= 2
    }
    return sample
}

internal fun liquidExifRotationDegrees(orientation: Int): Int = when (orientation) {
    ExifInterface.ORIENTATION_ROTATE_90 -> 90
    ExifInterface.ORIENTATION_ROTATE_180 -> 180
    ExifInterface.ORIENTATION_ROTATE_270 -> 270
    else -> 0
}

/**
 * Zero-permission in-app wallpaper storage backed by Android Photo Picker (`PickVisualMedia`).
 *
 * On Android 13+, `WallpaperManager.getWallpaperFile` throws `SecurityException` without
 * restricted storage permissions. Importing a wallpaper photo into app-private storage gives
 * Neo Launcher's AGSL Liquid Glass shaders pixel-accurate real-time refraction with zero runtime
 * permissions, and can optionally sync to Android's Home/Lock wallpaper via `SET_WALLPAPER`.
 */
object LiquidWallpaperStore {
    private const val FILE_NAME = "liquid_wallpaper.jpg"
    private const val TEMP_FILE_NAME = "liquid_wallpaper.jpg.tmp"
    private const val MAX_DIM_PX = 2400

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    fun exists(context: Context): Boolean {
        val f = file(context)
        return f.exists() && f.length() > 0L
    }

    fun load(context: Context): Bitmap? {
        val f = file(context)
        if (!f.exists() || f.length() <= 0L) return null
        return runCatching {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(f.absolutePath, opts)
        }.getOrNull()
    }

    fun importFromUri(
        context: Context,
        uri: Uri,
        syncToHome: Boolean = false,
        syncToLock: Boolean = false,
    ): Bitmap? {
        return runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeLiquidWallpaperSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIM_PX)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return@runCatching null

            val rotation = runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    liquidExifRotationDegrees(
                        exif.getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL,
                        ),
                    )
                } ?: 0
            }.getOrDefault(0)

            var processed = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(
                    decoded, 0, 0, decoded.width, decoded.height, matrix, true,
                )
                if (rotated !== decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }

            val longest = max(processed.width, processed.height)
            if (longest > MAX_DIM_PX) {
                val scale = MAX_DIM_PX.toFloat() / longest.toFloat()
                val newW = (processed.width * scale).toInt().coerceAtLeast(1)
                val newH = (processed.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(processed, newW, newH, true)
                if (scaled !== processed) processed.recycle()
                processed = scaled
            }

            val target = file(context)
            val tmp = File(context.filesDir, TEMP_FILE_NAME)
            FileOutputStream(tmp).use { out ->
                processed.compress(Bitmap.CompressFormat.JPEG, 92, out)
                out.flush()
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }

            if (syncToHome || syncToLock) {
                runCatching {
                    val flags = (if (syncToHome) WallpaperManager.FLAG_SYSTEM else 0) or
                        (if (syncToLock) WallpaperManager.FLAG_LOCK else 0)
                    if (flags != 0) {
                        WallpaperManager.getInstance(context).setBitmap(processed, null, true, flags)
                    }
                }
            }
            processed
        }.getOrNull()
    }

    fun clear(context: Context) {
        runCatching {
            file(context).delete()
            File(context.filesDir, TEMP_FILE_NAME).delete()
        }
    }
}

/**
 * Process-wide holder for the loaded sharp + softly blurred wallpaper textures and root viewport
 * geometry shared by all Liquid Glass icons, folders, and custom widgets in Neo Launcher.
 */
object LiquidGlassBackdropManager {
    interface Listener {
        fun onLiquidBackdropChanged()
    }

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    var sharpBitmap: Bitmap? = null
        private set

    @Volatile
    var blurredBitmap: Bitmap? = null
        private set

    @Volatile
    var generation: Int = 0
        private set

    @Volatile
    var viewportWidth: Int = 0
        private set

    @Volatile
    var viewportHeight: Int = 0
        private set

    @Volatile
    var viewportOriginX: Int = 0
        private set

    @Volatile
    var viewportOriginY: Int = 0
        private set

    @Volatile
    var tiltX: Float = 0f
        private set

    @Volatile
    var tiltY: Float = 0f
        private set

    @Volatile
    private var loadingFromDisk = false

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun updateViewport(width: Int, height: Int, originX: Int, originY: Int) {
        if (width <= 0 || height <= 0) return
        val changed = viewportWidth != width || viewportHeight != height ||
            viewportOriginX != originX || viewportOriginY != originY
        viewportWidth = width
        viewportHeight = height
        viewportOriginX = originX
        viewportOriginY = originY
        if (changed) {
            notifyListeners()
        }
    }

    fun updateTilt(pitchDeg: Float, rollDeg: Float) {
        tiltX = pitchDeg
        tiltY = rollDeg
    }

    fun ensureLoadedAsync(context: Context) {
        if (sharpBitmap != null || loadingFromDisk) return
        val appCtx = context.applicationContext
        if (!LiquidWallpaperStore.exists(appCtx)) return
        loadingFromDisk = true
        ioExecutor.execute {
            try {
                val bmp = LiquidWallpaperStore.load(appCtx)
                if (bmp != null) {
                    val blurred = buildBlurredBackdrop(bmp)
                    sharpBitmap = bmp
                    blurredBitmap = blurred
                    generation++
                    notifyListeners()
                }
            } finally {
                loadingFromDisk = false
            }
        }
    }

    fun setWallpaperBitmap(bitmap: Bitmap?) {
        if (bitmap == null) {
            sharpBitmap = null
            blurredBitmap = null
            generation++
            notifyListeners()
            return
        }
        ioExecutor.execute {
            val blurred = buildBlurredBackdrop(bitmap)
            sharpBitmap = bitmap
            blurredBitmap = blurred
            generation++
            notifyListeners()
        }
    }

    fun notifyAppearanceChanged() {
        notifyListeners()
    }

    private fun notifyListeners() {
        mainHandler.post {
            listeners.forEach { it.onLiquidBackdropChanged() }
        }
    }

    private fun buildBlurredBackdrop(source: Bitmap): Bitmap {
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val targetLong = 360
        val scale = (targetLong.toFloat() / max(srcW, srcH).toFloat()).coerceAtMost(0.35f)
        val smallW = (srcW * scale).roundToInt().coerceAtLeast(24)
        val smallH = (srcH * scale).roundToInt().coerceAtLeast(24)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        return fastBoxBlurBitmap(small, radius = 4, passes = 2)
    }

    private fun fastBoxBlurBitmap(source: Bitmap, radius: Int, passes: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 2 || h <= 2 || radius <= 0) return source.copy(Bitmap.Config.ARGB_8888, false)
        val src = IntArray(w * h)
        val tmp = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)
        val r = radius.coerceIn(1, max(1, min(w, h) / 2))
        val window = r * 2 + 1
        repeat(passes.coerceAtLeast(1)) {
            for (y in 0 until h) {
                val row = y * w
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (k in -r..r) {
                    val p = src[row + k.coerceIn(0, w - 1)]
                    sumR += (p ushr 16) and 0xFF
                    sumG += (p ushr 8) and 0xFF
                    sumB += p and 0xFF
                }
                for (x in 0 until w) {
                    tmp[row + x] = (0xFF shl 24) or
                        ((sumR / window) shl 16) or
                        ((sumG / window) shl 8) or
                        (sumB / window)
                    val outP = src[row + (x - r).coerceIn(0, w - 1)]
                    val inP = src[row + (x + r + 1).coerceIn(0, w - 1)]
                    sumR += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                    sumG += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                    sumB += (inP and 0xFF) - (outP and 0xFF)
                }
            }
            for (x in 0 until w) {
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (k in -r..r) {
                    val p = tmp[k.coerceIn(0, h - 1) * w + x]
                    sumR += (p ushr 16) and 0xFF
                    sumG += (p ushr 8) and 0xFF
                    sumB += p and 0xFF
                }
                for (y in 0 until h) {
                    src[y * w + x] = (0xFF shl 24) or
                        ((sumR / window) shl 16) or
                        ((sumG / window) shl 8) or
                        (sumB / window)
                    val outP = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                    val inP = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                    sumR += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                    sumG += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                    sumB += (inP and 0xFF) - (outP and 0xFF)
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(src, 0, w, 0, 0, w, h)
        }
    }
}
