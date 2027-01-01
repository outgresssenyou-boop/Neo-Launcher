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

package com.neoapps.neolauncher.liquid

import android.app.AlertDialog
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.text.InputType
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.android.launcher3.R
import com.android.launcher3.widget.custom.CustomAppWidgetProviderInfo
import com.android.systemui.plugins.CustomWidgetPlugin
import com.neoapps.neolauncher.NeoLauncher
import com.neoapps.neolauncher.htc.HTC_PRESET_PLACES
import com.neoapps.neolauncher.htc.HtcPlaceOption
import com.neoapps.neolauncher.htc.HtcWeatherEffectOverlayView
import com.neoapps.neolauncher.htc.HtcWeatherInfo
import com.neoapps.neolauncher.htc.HtcWeatherRepository
import com.neoapps.neolauncher.htc.HtcWeatherScene
import com.neoapps.neolauncher.htc.weatherCodeLabel
import com.neoapps.neolauncher.htc.weatherSceneFor
import com.neoapps.neolauncher.preferences.NeoPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// =================================================================================================
// 1. Liquid Glass Clock Widget (Resizable 2×1 .. 6×4, Real-Time 0s Drift)
// =================================================================================================

class LiquidClockWidgetPlugin(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CustomWidgetPlugin {

    override fun onViewCreated(parent: AppWidgetHostView) {
        parent.removeAllViews()
        parent.setPadding(0, 0, 0, 0)
        val view = LiquidClockWidgetView(parent.context)
        parent.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    override fun updateWidgetInfo(info: AppWidgetProviderInfo, context: Context) {
        info.label = context.getString(R.string.liquid_widget_clock_label)
        info.icon = R.mipmap.ic_launcher
        info.previewImage = R.drawable.liquid_widget_clock_preview
        info.resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
        if (info is CustomAppWidgetProviderInfo) {
            info.noPadding = true
            info.spanX = 4
            info.spanY = 2
            info.minSpanX = 2
            info.minSpanY = 1
            info.maxSpanX = 6
            info.maxSpanY = 4
        }
    }
}

class LiquidClockWidgetView(context: Context) : LiquidGlassPlateView(context) {

    private var timeText = "12:00"
    private var dateText = ""
    private var receiverRegistered = false

    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        setShadowLayer(8f, 0f, 2f, Color.argb(120, 0, 0, 0))
    }

    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 240, 246, 255)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(5f, 0f, 1.5f, Color.argb(115, 0, 0, 0))
    }

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            updateClockText()
            invalidate()
        }
    }

    init {
        updateClockText()
        setOnClickListener { openClockApp() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateClockText()
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
            val registered = runCatching {
                ContextCompat.registerReceiver(
                    context.applicationContext,
                    timeReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                true
            }.getOrDefault(false)
            receiverRegistered = registered
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        if (receiverRegistered) {
            runCatching { context.applicationContext.unregisterReceiver(timeReceiver) }
            receiverRegistered = false
        }
        super.onDetachedFromWindow()
    }

    private fun updateClockText() {
        val now = Date()
        val locale = Locale.getDefault()
        val is24 = android.text.format.DateFormat.is24HourFormat(context)
        timeText = SimpleDateFormat(if (is24) "HH:mm" else "h:mm", locale).format(now)
        val datePattern = if (locale.language == Locale.JAPANESE.language) {
            "M月d日 (E)"
        } else {
            "EEE, MMM d"
        }
        dateText = SimpleDateFormat(datePattern, locale).format(now)
    }

    private fun openClockApp() {
        val intents = listOf(
            Intent(AlarmClock.ACTION_SHOW_ALARMS),
            Intent(AlarmClock.ACTION_SET_ALARM),
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return
            }
        }
    }

    override fun onDrawLiquidContent(canvas: Canvas, plate: RectF, density: Float) {
        val padX = plate.width() * 0.08f
        val availW = (plate.width() - padX * 2f).coerceAtLeast(24f)
        val availH = plate.height()

        // Scale clock smoothly for any size from 2×1 up to 6×4.
        var timeSize = (availH * 0.48f).coerceIn(22f * density, 74f * density)
        timePaint.textSize = timeSize
        val measuredTimeW = timePaint.measureText(timeText)
        if (measuredTimeW > availW) {
            timeSize *= (availW / measuredTimeW)
            timePaint.textSize = timeSize
        }

        val dateSize = (timeSize * 0.28f).coerceIn(11f * density, 20f * density)
        datePaint.textSize = dateSize

        val timeFm = timePaint.fontMetrics
        val timeH = timeFm.descent - timeFm.ascent
        val dateFm = datePaint.fontMetrics
        val dateH = dateFm.descent - dateFm.ascent
        val gap = (availH * 0.04f).coerceIn(2f * density, 10f * density)

        val totalH = timeH + gap + dateH
        val startY = plate.centerY() - totalH * 0.5f
        val timeBaseline = startY - timeFm.ascent
        val dateBaseline = startY + timeH + gap - dateFm.ascent

        canvas.drawText(timeText, plate.centerX(), timeBaseline, timePaint)
        canvas.drawText(dateText, plate.centerX(), dateBaseline, datePaint)
    }
}

// =================================================================================================
// 2. Liquid Glass Memo Widget (Resizable 2×2 .. 6×5, Tap to Edit)
// =================================================================================================

class LiquidMemoWidgetPlugin(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CustomWidgetPlugin {

    override fun onViewCreated(parent: AppWidgetHostView) {
        parent.removeAllViews()
        parent.setPadding(0, 0, 0, 0)
        val view = LiquidMemoWidgetView(parent.context, parent.appWidgetId)
        parent.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    override fun updateWidgetInfo(info: AppWidgetProviderInfo, context: Context) {
        info.label = context.getString(R.string.liquid_widget_memo_label)
        info.icon = R.mipmap.ic_launcher
        info.previewImage = R.drawable.liquid_widget_memo_preview
        info.resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
        if (info is CustomAppWidgetProviderInfo) {
            info.noPadding = true
            info.spanX = 3
            info.spanY = 2
            info.minSpanX = 2
            info.minSpanY = 2
            info.maxSpanX = 6
            info.maxSpanY = 5
        }
    }
}

class LiquidMemoWidgetView(
    context: Context,
    private val widgetId: Int,
) : LiquidGlassPlateView(context), LiquidWidgetStore.ChangeListener {

    private var titleText = ""
    private var bodyText = ""

    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setShadowLayer(4f, 0f, 1.2f, Color.argb(110, 0, 0, 0))
    }

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 225, 238, 255)
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(64, 255, 255, 255)
    }

    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(238, 244, 248, 255)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setShadowLayer(3.5f, 0f, 1f, Color.argb(105, 0, 0, 0))
    }

    init {
        reloadData()
        setOnClickListener { openEditDialog() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        LiquidWidgetStore.addListener(this)
        reloadData()
    }

    override fun onDetachedFromWindow() {
        LiquidWidgetStore.removeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onLiquidWidgetDataChanged() {
        reloadData()
        invalidate()
    }

    private fun reloadData() {
        titleText = LiquidWidgetStore.getMemoTitle(
            context,
            widgetId,
            context.getString(R.string.liquid_widget_memo_default_title),
        )
        bodyText = LiquidWidgetStore.getMemoBody(
            context,
            widgetId,
            context.getString(R.string.liquid_widget_memo_default_body),
        )
    }

    private fun openEditDialog() {
        val density = resources.displayMetrics.density
        val pad = (18f * density).roundToInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10f * density).roundToInt(), pad, 0)
        }

        val titleInput = EditText(context).apply {
            hint = context.getString(R.string.liquid_widget_memo_title_hint)
            setText(titleText)
            setSingleLine(true)
        }
        val bodyInput = EditText(context).apply {
            hint = context.getString(R.string.liquid_widget_memo_body_hint)
            setText(bodyText)
            minLines = 4
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        container.addView(titleInput)
        container.addView(bodyInput)

        runCatching {
            AlertDialog.Builder(context)
                .setTitle(R.string.liquid_widget_memo_edit_title)
                .setView(container)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val newTitle = titleInput.text?.toString().orEmpty()
                        .ifBlank { context.getString(R.string.liquid_widget_memo_default_title) }
                    val newBody = bodyInput.text?.toString().orEmpty()
                    LiquidWidgetStore.saveMemo(context, widgetId, newTitle, newBody)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    override fun onDrawLiquidContent(canvas: Canvas, plate: RectF, density: Float) {
        val padX = (14f * density).coerceAtMost(plate.width() * 0.12f)
        val padY = (12f * density).coerceAtMost(plate.height() * 0.12f)
        val contentW = (plate.width() - padX * 2f).coerceAtLeast(16f)

        val titleSize = (plate.height() * 0.11f).coerceIn(13f * density, 18f * density)
        titlePaint.textSize = titleSize
        hintPaint.textSize = (titleSize * 0.78f).coerceIn(10f * density, 13f * density)

        val titleFm = titlePaint.fontMetrics
        val headerBottom = plate.top + padY + (titleFm.descent - titleFm.ascent)
        val titleBaseline = plate.top + padY - titleFm.ascent

        val editCue = context.getString(R.string.liquid_widget_memo_tap_edit)
        val cueWidth = hintPaint.measureText(editCue) + 8f * density
        val ellipsizedTitle = TextUtils.ellipsize(
            titleText,
            TextPaint(titlePaint),
            (contentW - cueWidth).coerceAtLeast(24f),
            TextUtils.TruncateAt.END,
        ).toString()

        canvas.drawText(ellipsizedTitle, plate.left + padX, titleBaseline, titlePaint)
        canvas.drawText(editCue, plate.right - padX, titleBaseline, hintPaint)

        val divY = headerBottom + 5f * density
        dividerPaint.strokeWidth = 1f * density
        canvas.drawLine(plate.left + padX, divY, plate.right - padX, divY, dividerPaint)

        val bodyTop = divY + 7f * density
        val bodyAvailH = (plate.bottom - padY - bodyTop).coerceAtLeast(12f)
        val bodySize = (plate.height() * 0.095f).coerceIn(12f * density, 16f * density)
        bodyPaint.textSize = bodySize
        val lineHeight = (bodyPaint.fontMetrics.descent - bodyPaint.fontMetrics.ascent) * 1.15f
        val maxLines = (bodyAvailH / lineHeight.coerceAtLeast(1f)).toInt().coerceAtLeast(1)

        val displayBody = bodyText.ifBlank { context.getString(R.string.liquid_widget_memo_default_body) }
        val layout = StaticLayout.Builder.obtain(
            displayBody,
            0,
            displayBody.length,
            bodyPaint,
            contentW.roundToInt().coerceAtLeast(16),
        )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxLines)
            .build()

        canvas.save()
        canvas.translate(plate.left + padX, bodyTop)
        layout.draw(canvas)
        canvas.restore()
    }
}

// =================================================================================================
// 3. Liquid Glass AI Panel Widget (Resizable 2×2 .. 6×5, Gemini BYOK)
// =================================================================================================

class LiquidAiWidgetPlugin(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CustomWidgetPlugin {

    override fun onViewCreated(parent: AppWidgetHostView) {
        parent.removeAllViews()
        parent.setPadding(0, 0, 0, 0)
        val view = LiquidAiWidgetView(parent.context)
        parent.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    override fun updateWidgetInfo(info: AppWidgetProviderInfo, context: Context) {
        info.label = context.getString(R.string.liquid_widget_ai_label)
        info.icon = R.mipmap.ic_launcher
        info.previewImage = R.drawable.liquid_widget_ai_preview
        info.resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
        if (info is CustomAppWidgetProviderInfo) {
            info.noPadding = true
            info.spanX = 4
            info.spanY = 2
            info.minSpanX = 2
            info.minSpanY = 2
            info.maxSpanX = 6
            info.maxSpanY = 5
        }
    }
}

class LiquidAiWidgetView(context: Context) :
    LiquidGlassPlateView(context),
    LiquidWidgetStore.ChangeListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var titleText = ""
    private var answerText = ""
    private var updatedAtText = ""
    @Volatile
    private var isLoading = false

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(66, 130, 195, 255)
    }

    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setShadowLayer(4f, 0f, 1.2f, Color.argb(115, 0, 0, 0))
    }

    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(195, 210, 232, 255)
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(68, 255, 255, 255)
    }

    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 244, 248, 255)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setShadowLayer(3.5f, 0f, 1f, Color.argb(105, 0, 0, 0))
    }

    init {
        reloadData()
        setOnClickListener { openAiDialog() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        LiquidWidgetStore.addListener(this)
        reloadData()
    }

    override fun onDetachedFromWindow() {
        LiquidWidgetStore.removeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onLiquidWidgetDataChanged() {
        reloadData()
        invalidate()
    }

    private fun reloadData() {
        titleText = LiquidWidgetStore.getAiTitle(
            context,
            context.getString(R.string.liquid_widget_ai_default_title),
        )
        answerText = LiquidWidgetStore.getAiAnswer(
            context,
            context.getString(R.string.liquid_widget_ai_default_body),
        )
        updatedAtText = LiquidWidgetStore.getAiUpdatedAt(context)
    }

    private fun openAiDialog() {
        val density = resources.displayMetrics.density
        val pad = (18f * density).roundToInt()

        val scroll = ScrollView(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10f * density).roundToInt(), pad, (8f * density).roundToInt())
        }
        scroll.addView(container)

        fun addLabel(resId: Int) {
            container.addView(
                TextView(context).apply {
                    setText(resId)
                    textSize = 12f
                    setPadding(0, (8f * density).roundToInt(), 0, (2f * density).roundToInt())
                }
            )
        }

        addLabel(R.string.liquid_widget_ai_title_field)
        val titleInput = EditText(context).apply {
            setText(titleText)
            setSingleLine(true)
        }
        container.addView(titleInput)

        addLabel(R.string.liquid_widget_ai_prompt_field)
        val promptInput = EditText(context).apply {
            setText(
                LiquidWidgetStore.getAiPrompt(
                    context,
                    context.getString(R.string.liquid_widget_ai_default_prompt),
                )
            )
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        container.addView(promptInput)

        val includeWeatherBox = CheckBox(context).apply {
            setText(R.string.liquid_widget_ai_include_weather)
            isChecked = LiquidWidgetStore.isAiIncludeWeather(context)
        }
        container.addView(includeWeatherBox)

        val existingKey = LiquidWidgetStore.getAiApiKey(context)
        addLabel(R.string.liquid_widget_ai_api_key_field)
        val apiKeyInput = EditText(context).apply {
            hint = if (existingKey.isNotEmpty()) {
                context.getString(R.string.liquid_widget_ai_api_key_saved_hint)
            } else {
                context.getString(R.string.liquid_widget_ai_api_key_hint)
            }
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(apiKeyInput)

        runCatching {
            AlertDialog.Builder(context)
                .setTitle(R.string.liquid_widget_ai_dialog_title)
                .setView(scroll)
                .setPositiveButton(R.string.liquid_widget_ai_ask_now) { _, _ ->
                    val newTitle = titleInput.text?.toString().orEmpty()
                        .ifBlank { context.getString(R.string.liquid_widget_ai_default_title) }
                    val newPrompt = promptInput.text?.toString().orEmpty()
                        .ifBlank { context.getString(R.string.liquid_widget_ai_default_prompt) }
                    val enteredKey = apiKeyInput.text?.toString()?.trim().orEmpty()
                    val keyToSave = enteredKey.takeIf { it.isNotEmpty() }
                    LiquidWidgetStore.saveAiSettings(
                        context = context,
                        title = newTitle,
                        prompt = newPrompt,
                        apiKey = keyToSave,
                        includeWeather = includeWeatherBox.isChecked,
                    )
                    val activeKey = enteredKey.ifEmpty { existingKey }
                    runGeminiQuery(activeKey, newPrompt, includeWeatherBox.isChecked)
                }
                .setNeutralButton(R.string.liquid_widget_ai_save_only) { _, _ ->
                    val newTitle = titleInput.text?.toString().orEmpty()
                        .ifBlank { context.getString(R.string.liquid_widget_ai_default_title) }
                    val newPrompt = promptInput.text?.toString().orEmpty()
                    val enteredKey = apiKeyInput.text?.toString()?.trim().orEmpty()
                    LiquidWidgetStore.saveAiSettings(
                        context = context,
                        title = newTitle,
                        prompt = newPrompt,
                        apiKey = enteredKey.takeIf { it.isNotEmpty() },
                        includeWeather = includeWeatherBox.isChecked,
                    )
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun runGeminiQuery(apiKey: String, basePrompt: String, includeWeather: Boolean) {
        if (apiKey.isBlank()) {
            Toast.makeText(context, R.string.liquid_widget_ai_need_key, Toast.LENGTH_SHORT).show()
            return
        }
        if (isLoading) return
        isLoading = true
        invalidate()

        val fullPrompt = buildString {
            if (includeWeather) {
                val place = HtcWeatherRepository.currentPlace()
                val weather = HtcWeatherRepository.getCachedWeather(context, place.id)
                if (weather != null) {
                    append("[現在の天気] ")
                    append(place.label)
                    append(" ")
                    append(weatherCodeLabel(weather.code))
                    append(" ")
                    append("${weather.temp.roundToInt()}°C")
                    weather.maxTemp?.let { append(" 最高${it.roundToInt()}°C") }
                    weather.minTemp?.let { append(" 最低${it.roundToInt()}°C") }
                    weather.precipProb?.let { append(" 降水確率${it}%") }
                    append("\n")
                }
            }
            append(basePrompt)
            append("\n(ホーム画面のウィジェット表示用なので、箇条書きやMarkdown記号を使わず3行以内で簡潔に答えてください)")
        }

        val appCtx = context.applicationContext
        kotlin.concurrent.thread(name = "neo-liquid-ai-query") {
            val result = LiquidGeminiClient.query(apiKey, fullPrompt)
            mainHandler.post {
                isLoading = false
                result.onSuccess { text ->
                    LiquidWidgetStore.saveAiAnswer(appCtx, text)
                }.onFailure { err ->
                    val msg = err.message ?: "Error"
                    Toast.makeText(
                        appCtx,
                        appCtx.getString(R.string.liquid_widget_ai_error, msg),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                invalidate()
            }
        }
    }

    override fun onDrawLiquidContent(canvas: Canvas, plate: RectF, density: Float) {
        val padX = (14f * density).coerceAtMost(plate.width() * 0.12f)
        val padY = (12f * density).coerceAtMost(plate.height() * 0.12f)
        val contentW = (plate.width() - padX * 2f).coerceAtLeast(16f)

        val titleSize = (plate.height() * 0.11f).coerceIn(13f * density, 18f * density)
        titlePaint.textSize = titleSize
        statusPaint.textSize = (titleSize * 0.78f).coerceIn(10f * density, 13f * density)

        val titleFm = titlePaint.fontMetrics
        val headerH = titleFm.descent - titleFm.ascent
        val headerBottom = plate.top + padY + headerH
        val titleBaseline = plate.top + padY - titleFm.ascent

        val statusLabel = when {
            isLoading -> context.getString(R.string.liquid_widget_ai_thinking)
            updatedAtText.isNotEmpty() -> updatedAtText
            else -> context.getString(R.string.liquid_widget_ai_tap_ask)
        }
        val statusW = statusPaint.measureText(statusLabel) + 8f * density

        val headerTitle = "✦ $titleText"
        val ellipsizedTitle = TextUtils.ellipsize(
            headerTitle,
            TextPaint(titlePaint),
            (contentW - statusW).coerceAtLeast(24f),
            TextUtils.TruncateAt.END,
        ).toString()

        // Subtle luminous pill behind "✦" sparkle
        val badgeRadius = (headerH * 0.46f)
        canvas.drawCircle(
            plate.left + padX + badgeRadius * 0.75f,
            plate.top + padY + headerH * 0.5f,
            badgeRadius,
            badgeBgPaint,
        )

        canvas.drawText(ellipsizedTitle, plate.left + padX, titleBaseline, titlePaint)
        canvas.drawText(statusLabel, plate.right - padX, titleBaseline, statusPaint)

        val divY = headerBottom + 5f * density
        dividerPaint.strokeWidth = 1f * density
        canvas.drawLine(plate.left + padX, divY, plate.right - padX, divY, dividerPaint)

        val bodyTop = divY + 7f * density
        val bodyAvailH = (plate.bottom - padY - bodyTop).coerceAtLeast(12f)
        val bodySize = (plate.height() * 0.095f).coerceIn(12f * density, 16f * density)
        bodyPaint.textSize = bodySize
        val lineHeight = (bodyPaint.fontMetrics.descent - bodyPaint.fontMetrics.ascent) * 1.18f
        val maxLines = (bodyAvailH / lineHeight.coerceAtLeast(1f)).toInt().coerceAtLeast(1)

        val shownText = if (isLoading) {
            context.getString(R.string.liquid_widget_ai_thinking_body)
        } else {
            answerText
        }
        val layout = StaticLayout.Builder.obtain(
            shownText,
            0,
            shownText.length,
            bodyPaint,
            contentW.roundToInt().coerceAtLeast(16),
        )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.18f)
            .setIncludePad(false)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxLines)
            .build()

        canvas.save()
        canvas.translate(plate.left + padX, bodyTop)
        layout.draw(canvas)
        canvas.restore()
    }
}

// =================================================================================================
// 4. Liquid Glass Weather Widget (Resizable 2×2 .. 6×4, Open-Meteo + HTC Effect / Custom Link)
// =================================================================================================

class LiquidWeatherWidgetPlugin(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CustomWidgetPlugin {

    override fun onViewCreated(parent: AppWidgetHostView) {
        parent.removeAllViews()
        parent.setPadding(0, 0, 0, 0)
        val view = LiquidWeatherWidgetView(parent.context)
        parent.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    override fun updateWidgetInfo(info: AppWidgetProviderInfo, context: Context) {
        info.label = context.getString(R.string.liquid_widget_weather_label)
        info.icon = R.mipmap.ic_launcher
        info.previewImage = R.drawable.liquid_widget_weather_preview
        info.resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
        if (info is CustomAppWidgetProviderInfo) {
            info.noPadding = true
            info.spanX = 4
            info.spanY = 2
            info.minSpanX = 2
            info.minSpanY = 2
            info.maxSpanX = 6
            info.maxSpanY = 4
        }
    }
}

class LiquidWeatherWidgetView(context: Context) :
    LiquidGlassPlateView(context),
    HtcWeatherRepository.Listener {

    private var place: HtcPlaceOption = HtcWeatherRepository.currentPlace()
    private var weather: HtcWeatherInfo? = HtcWeatherRepository.getCachedWeather(context, place.id)
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private val settingsHitRect = RectF()

    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        setShadowLayer(8f, 0f, 2f, Color.argb(120, 0, 0, 0))
    }

    private val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setShadowLayer(4f, 0f, 1.2f, Color.argb(115, 0, 0, 0))
    }

    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(228, 232, 242, 255)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setShadowLayer(3.5f, 0f, 1f, Color.argb(105, 0, 0, 0))
    }

    private val forecastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 236, 244, 255)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }

    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 255, 255, 255)
    }

    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        setShadowLayer(6f, 0f, 1.5f, Color.argb(100, 0, 0, 0))
    }

    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(238, 255, 255, 255)
        style = Paint.Style.FILL
        setShadowLayer(6f, 0f, 1.5f, Color.argb(100, 0, 0, 0))
    }

    private val glyphPath = Path()

    init {
        setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_UP) {
                lastTouchX = event.x
                lastTouchY = event.y
            }
            false
        }
        setOnClickListener { handleTap() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        HtcWeatherRepository.addListener(context, this)
    }

    override fun onDetachedFromWindow() {
        HtcWeatherRepository.removeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onHtcWeatherUpdated(place: HtcPlaceOption, weather: HtcWeatherInfo?) {
        this.place = place
        this.weather = weather
        invalidate()
    }

    private fun handleTap() {
        if (settingsHitRect.contains(lastTouchX, lastTouchY)) {
            openWeatherSettingsDialog()
            return
        }
        HtcWeatherRepository.refreshNow(context, force = true)
        val customUrl = LiquidWidgetStore.getWeatherTapUrl(context)
        if (customUrl.isNotEmpty()) {
            val normalized = if (customUrl.startsWith("http://") || customUrl.startsWith("https://")) {
                customUrl
            } else {
                "https://$customUrl"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return
            }
        }
        val launcher = runCatching { NeoLauncher.getLauncher(context) }.getOrNull()
        if (launcher != null && HtcWeatherRepository.isTapEffectEnabled()) {
            val scene = weather?.let { weatherSceneFor(it.code, it.isDay) }
                ?: HtcWeatherRepository.currentScene(context)
            HtcWeatherEffectOverlayView.show(launcher, scene)
        }
    }

    private fun openWeatherSettingsDialog() {
        val density = resources.displayMetrics.density
        val pad = (18f * density).roundToInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10f * density).roundToInt(), pad, 0)
        }

        val currentId = place.id
        var selectedIndex = HTC_PRESET_PLACES.indexOfFirst { it.id == currentId }.coerceAtLeast(0)

        val placeLabels = HTC_PRESET_PLACES.map { "${it.label} (${it.detail})" }.toTypedArray()
        val placePickerBtn = TextView(context).apply {
            text = "${context.getString(R.string.liquid_widget_weather_place_label)}: ${placeLabels[selectedIndex]}"
            textSize = 15f
            setPadding(0, (8f * density).roundToInt(), 0, (12f * density).roundToInt())
            setOnClickListener {
                AlertDialog.Builder(context)
                    .setTitle(R.string.liquid_widget_weather_place_label)
                    .setSingleChoiceItems(placeLabels, selectedIndex) { d, which ->
                        selectedIndex = which
                        text = "${context.getString(R.string.liquid_widget_weather_place_label)}: ${placeLabels[selectedIndex]}"
                        d.dismiss()
                    }
                    .show()
            }
        }
        container.addView(placePickerBtn)

        container.addView(
            TextView(context).apply {
                setText(R.string.liquid_widget_weather_url_label)
                textSize = 12f
            }
        )
        val urlInput = EditText(context).apply {
            hint = "https://weather.yahoo.co.jp/..."
            setText(LiquidWidgetStore.getWeatherTapUrl(context))
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        container.addView(urlInput)

        runCatching {
            AlertDialog.Builder(context)
                .setTitle(R.string.liquid_widget_weather_settings_title)
                .setView(container)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val chosen = HTC_PRESET_PLACES[selectedIndex]
                    if (chosen.id != place.id) {
                        NeoPrefs.getInstance().htcPlaceId.setValue(chosen.id)
                        HtcWeatherRepository.onLocationChanged(context)
                    }
                    LiquidWidgetStore.saveWeatherTapUrl(context, urlInput.text?.toString().orEmpty())
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    override fun onDrawLiquidContent(canvas: Canvas, plate: RectF, density: Float) {
        val padX = (14f * density).coerceAtMost(plate.width() * 0.10f)
        val padY = (12f * density).coerceAtMost(plate.height() * 0.10f)
        val w = weather
        val scene = w?.let { weatherSceneFor(it.code, it.isDay) } ?: HtcWeatherScene.SUNNY_DAY

        val showForecastRow = (w?.daily?.size ?: 0) >= 3 &&
            plate.width() >= 210f * density &&
            plate.height() >= 125f * density

        val mainBottom = if (showForecastRow) plate.bottom - plate.height() * 0.34f else plate.bottom - padY
        val mainTop = plate.top + padY
        val mainH = (mainBottom - mainTop).coerceAtLeast(32f)

        // Top-right corner hit target for quick city / tap-link settings
        val gearSize = 26f * density
        settingsHitRect.set(
            plate.right - padX - gearSize,
            plate.top + padY * 0.5f,
            plate.right - padX * 0.3f,
            plate.top + padY * 0.5f + gearSize,
        )

        val glyphSize = min(mainH * 0.66f, plate.width() * 0.24f).coerceIn(28f * density, 62f * density)
        val glyphCx = plate.left + padX + glyphSize * 0.52f
        val glyphCy = mainTop + mainH * 0.50f
        drawMonochromeWeatherGlyph(canvas, scene, glyphCx, glyphCy, glyphSize * 0.5f, density)

        val infoLeft = glyphCx + glyphSize * 0.68f
        val tempText = w?.let { "${it.temp.roundToInt()}°" } ?: "--°"
        val tempSize = (mainH * 0.52f).coerceIn(22f * density, 48f * density)
        tempPaint.textSize = tempSize
        val tempFm = tempPaint.fontMetrics
        val tempBaseline = mainTop + mainH * 0.48f - (tempFm.ascent + tempFm.descent) * 0.5f
        canvas.drawText(tempText, infoLeft, tempBaseline, tempPaint)

        val tempWidth = tempPaint.measureText(tempText)
        val rightColLeft = infoLeft + tempWidth + 10f * density
        val rightColW = (plate.right - padX - rightColLeft).coerceAtLeast(0f)

        if (rightColW >= 54f * density) {
            cityPaint.textSize = (mainH * 0.20f).coerceIn(12f * density, 17f * density)
            detailPaint.textSize = (mainH * 0.16f).coerceIn(10.5f * density, 14f * density)

            val condLabel = w?.let { weatherCodeLabel(it.code) }
                ?: context.getString(R.string.liquid_widget_weather_loading)
            val rangeLine = if (w?.maxTemp != null && w.minTemp != null) {
                val precip = w.precipProb?.let { "  ☂$it%" }.orEmpty()
                "↑${w.maxTemp.roundToInt()}° ↓${w.minTemp.roundToInt()}°$precip"
            } else {
                ""
            }

            val cityClip = TextUtils.ellipsize(
                "${place.label} ⚙",
                TextPaint(cityPaint),
                rightColW,
                TextUtils.TruncateAt.END,
            ).toString()
            val condClip = TextUtils.ellipsize(
                condLabel,
                TextPaint(detailPaint),
                rightColW,
                TextUtils.TruncateAt.END,
            ).toString()

            val lineGap = detailPaint.textSize * 1.25f
            val blockMid = mainTop + mainH * 0.50f
            canvas.drawText(cityClip, rightColLeft, blockMid - lineGap * 0.65f, cityPaint)
            canvas.drawText(condClip, rightColLeft, blockMid + lineGap * 0.30f, detailPaint)
            if (rangeLine.isNotEmpty()) {
                val rangeClip = TextUtils.ellipsize(
                    rangeLine,
                    TextPaint(detailPaint),
                    rightColW,
                    TextUtils.TruncateAt.END,
                ).toString()
                canvas.drawText(rangeClip, rightColLeft, blockMid + lineGap * 1.25f, detailPaint)
            }
        } else {
            // Compact square layout (2×2): place + condition neatly under the main temp
            cityPaint.textSize = (mainH * 0.17f).coerceIn(11f * density, 15f * density)
            val label = "${place.label} · ${w?.let { weatherCodeLabel(it.code) } ?: "--"}"
            val clipped = TextUtils.ellipsize(
                label,
                TextPaint(cityPaint),
                (plate.width() - padX * 2f).coerceAtLeast(16f),
                TextUtils.TruncateAt.END,
            ).toString()
            canvas.drawText(clipped, plate.left + padX, plate.bottom - padY * 0.9f, cityPaint)
        }

        if (showForecastRow && w != null) {
            val divY = mainBottom + 2f * density
            dividerPaint.strokeWidth = 1f * density
            canvas.drawLine(plate.left + padX, divY, plate.right - padX, divY, dividerPaint)

            val days = w.daily.take(4)
            val slotW = (plate.width() - padX * 2f) / days.size.coerceAtLeast(1)
            val rowTop = divY + 5f * density
            val rowH = (plate.bottom - padY * 0.7f - rowTop).coerceAtLeast(16f)
            forecastPaint.textSize = (rowH * 0.32f).coerceIn(10f * density, 13f * density)

            for (i in days.indices) {
                val d = days[i]
                val cx = plate.left + padX + slotW * (i + 0.5f)
                canvas.drawText(d.dayLabel, cx, rowTop + forecastPaint.textSize, forecastPaint)
                val maxT = d.maxTemp?.roundToInt()?.let { "${it}°" } ?: "--"
                val minT = d.minTemp?.roundToInt()?.let { "${it}°" } ?: "--"
                canvas.drawText("$maxT / $minT", cx, rowTop + rowH - 2f * density, forecastPaint)
            }
        }
    }

    private fun drawMonochromeWeatherGlyph(
        canvas: Canvas,
        scene: HtcWeatherScene,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
    ) {
        glyphStroke.strokeWidth = (r * 0.11f).coerceIn(1.6f * density, 3.2f * density)
        when (scene) {
            HtcWeatherScene.SUNNY_DAY -> {
                canvas.drawCircle(cx, cy, r * 0.44f, glyphFill)
                for (i in 0 until 8) {
                    val angle = Math.toRadians(i * 45.0)
                    val inner = r * 0.64f
                    val outer = r * 0.92f
                    canvas.drawLine(
                        cx + (cos(angle) * inner).toFloat(),
                        cy + (sin(angle) * inner).toFloat(),
                        cx + (cos(angle) * outer).toFloat(),
                        cy + (sin(angle) * outer).toFloat(),
                        glyphStroke,
                    )
                }
            }

            HtcWeatherScene.CLEAR_NIGHT -> {
                glyphPath.reset()
                val moonR = r * 0.68f
                glyphPath.addCircle(cx, cy, moonR, Path.Direction.CW)
                val cut = Path().apply {
                    addCircle(cx + moonR * 0.44f, cy - moonR * 0.28f, moonR * 0.80f, Path.Direction.CW)
                }
                glyphPath.op(cut, Path.Op.DIFFERENCE)
                canvas.drawPath(glyphPath, glyphFill)
            }

            HtcWeatherScene.PARTLY_CLOUDY -> {
                // Sun peeking top-right behind crisp frosted cloud
                canvas.drawCircle(cx + r * 0.28f, cy - r * 0.26f, r * 0.30f, glyphFill)
                drawCloudShape(canvas, cx - r * 0.06f, cy + r * 0.16f, r * 0.78f)
            }

            HtcWeatherScene.CLOUDY -> {
                drawCloudShape(canvas, cx, cy + r * 0.06f, r * 0.86f)
            }

            HtcWeatherScene.RAIN -> {
                drawCloudShape(canvas, cx, cy - r * 0.12f, r * 0.78f)
                for (i in -1..1) {
                    val rx = cx + i * r * 0.30f
                    canvas.drawLine(rx, cy + r * 0.34f, rx - r * 0.12f, cy + r * 0.70f, glyphStroke)
                }
            }

            HtcWeatherScene.THUNDERSTORM -> {
                drawCloudShape(canvas, cx, cy - r * 0.16f, r * 0.78f)
                glyphPath.reset()
                glyphPath.moveTo(cx + r * 0.08f, cy + r * 0.20f)
                glyphPath.lineTo(cx - r * 0.18f, cy + r * 0.52f)
                glyphPath.lineTo(cx + r * 0.02f, cy + r * 0.52f)
                glyphPath.lineTo(cx - r * 0.12f, cy + r * 0.86f)
                canvas.drawPath(glyphPath, glyphStroke)
            }

            HtcWeatherScene.SNOW -> {
                drawCloudShape(canvas, cx, cy - r * 0.14f, r * 0.78f)
                for (i in -1..1) {
                    canvas.drawCircle(cx + i * r * 0.30f, cy + r * 0.54f, r * 0.085f, glyphFill)
                }
            }
        }
    }

    private fun drawCloudShape(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        val w = scale * 1.15f
        val h = scale * 0.52f
        val baseRect = RectF(cx - w * 0.5f, cy - h * 0.35f, cx + w * 0.5f, cy + h * 0.65f)
        canvas.drawRoundRect(baseRect, h * 0.5f, h * 0.5f, glyphFill)
        canvas.drawCircle(cx - w * 0.16f, cy - h * 0.28f, scale * 0.33f, glyphFill)
        canvas.drawCircle(cx + w * 0.18f, cy - h * 0.12f, scale * 0.24f, glyphFill)
    }
}
