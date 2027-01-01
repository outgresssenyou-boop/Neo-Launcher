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

import com.neoapps.neolauncher.preferences.NeoPrefs

/**
 * Fast Java/Kotlin bridge reading live Liquid Glass preferences without allocations during draw.
 */
object LiquidGlassConfig {

    @JvmStatic
    fun isLiquidIconsEnabled(): Boolean =
        runCatching { NeoPrefs.getInstance().liquidIconsEnabled.getValue() }.getOrDefault(false)

    @JvmStatic
    fun isLiquidFoldersEnabled(): Boolean =
        runCatching { NeoPrefs.getInstance().liquidFoldersEnabled.getValue() }.getOrDefault(false)

    @JvmStatic
    fun isLiquidMonoIconsEnabled(): Boolean =
        runCatching { NeoPrefs.getInstance().liquidMonoIcons.getValue() }.getOrDefault(false)

    @JvmStatic
    fun getGlassOpacity(): Float =
        runCatching { NeoPrefs.getInstance().liquidGlassOpacity.getValue().coerceIn(0.20f, 1.0f) }
            .getOrDefault(0.88f)

    @JvmStatic
    fun shouldDrawBackdrop(): Boolean =
        LiquidGlassBackdropManager.sharpBitmap != null

    @JvmStatic
    fun hasActiveGlassUi(): Boolean =
        isLiquidIconsEnabled() ||
            isLiquidFoldersEnabled() ||
            LiquidGlassPlateView.hasAttachedWidgets()
}
