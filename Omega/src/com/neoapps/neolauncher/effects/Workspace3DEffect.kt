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

import android.content.Context
import androidx.annotation.StringRes
import com.android.launcher3.R

/**
 * Available 3D workspace page transition effects inspired by SPB Shell 3D.
 */
enum class Workspace3DEffect(
    val id: String,
    @StringRes val titleRes: Int,
) {
    SPB_CAROUSEL("spb_carousel", R.string.effect_3d_spb_carousel),
    CUBE_OUTSIDE("cube_outside", R.string.effect_3d_cube_outside),
    CUBE_INSIDE("cube_inside", R.string.effect_3d_cube_inside),
    CYLINDER("cylinder", R.string.effect_3d_cylinder),
    TURNTABLE("turntable", R.string.effect_3d_turntable),
    DEPTH_STACK("depth_stack", R.string.effect_3d_depth_stack),
    FLIP_3D("flip_3d", R.string.effect_3d_flip),
    NONE("none", R.string.effect_3d_none);

    companion object {
        @JvmStatic
        fun fromId(id: String?): Workspace3DEffect {
            return entries.firstOrNull { it.id == id } ?: SPB_CAROUSEL
        }

        fun entriesMap(context: Context): Map<String, String> {
            return entries.associate { it.id to context.getString(it.titleRes) }
        }
    }
}
