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

package com.neoapps.neolauncher.htc

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import com.android.launcher3.R
import com.android.launcher3.widget.custom.CustomAppWidgetProviderInfo
import com.android.systemui.plugins.CustomWidgetPlugin

/**
 * Built-in Neo Launcher custom widget plugin providing the native real-time
 * HTC Sense-style 3D flip clock + weather widget inside the standard widget picker.
 */
class HtcFlipClockWidgetPlugin(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CustomWidgetPlugin {

    override fun onViewCreated(parent: AppWidgetHostView) {
        parent.removeAllViews()
        parent.setPadding(0, 0, 0, 0)
        val view = HtcFlipClockWidgetView(parent.context)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        parent.addView(view, lp)
    }

    override fun updateWidgetInfo(info: AppWidgetProviderInfo, context: Context) {
        info.label = context.getString(R.string.htc_widget_clock_label)
        info.icon = R.mipmap.ic_launcher
        info.previewImage = R.drawable.htc_widget_clock_preview
        info.resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
        if (info is CustomAppWidgetProviderInfo) {
            info.noPadding = true
            info.spanX = 4
            info.spanY = 3
            info.minSpanX = 3
            info.minSpanY = 2
            info.maxSpanX = 6
            info.maxSpanY = 5
        }
    }
}

/**
 * Built-in Neo Launcher custom widget plugin providing the native HTC Sense-style
 * 4-day weather forecast widget inside the standard widget picker.
 */
class HtcForecastWidgetPlugin(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CustomWidgetPlugin {

    override fun onViewCreated(parent: AppWidgetHostView) {
        parent.removeAllViews()
        parent.setPadding(0, 0, 0, 0)
        val view = HtcForecastWidgetView(parent.context)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        parent.addView(view, lp)
    }

    override fun updateWidgetInfo(info: AppWidgetProviderInfo, context: Context) {
        info.label = context.getString(R.string.htc_widget_forecast_label)
        info.icon = R.mipmap.ic_launcher
        info.previewImage = R.drawable.htc_widget_forecast_preview
        info.resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
        if (info is CustomAppWidgetProviderInfo) {
            info.noPadding = true
            info.spanX = 4
            info.spanY = 2
            info.minSpanX = 3
            info.minSpanY = 2
            info.maxSpanX = 6
            info.maxSpanY = 4
        }
    }
}
