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

package com.neoapps.neolauncher.gestures.handlers

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.android.launcher3.R
import com.neoapps.neolauncher.util.prefs
import java.util.Locale

data class LockScreenCandidate(
    val label: String,
    val packageName: String,
    val className: String,
) {
    val componentKey: String
        get() = "$packageName/$className"
}

/**
 * Resolves and launches an installed Lock Screen / Screen Off utility app so
 * double-tap-to-sleep works with fingerprint unlock and without requiring
 * Neo Launcher's Accessibility Service to stay enabled.
 */
object LockScreenAppResolver {

    const val AUTO_KEY = "auto"

    private val EXACT_LABELS = setOf(
        "lock screen",
        "lockscreen",
        "screen off",
        "screenoff",
        "screen lock",
        "screenlock",
        "lock now",
        "画面オフ",
        "画面ロック",
        "画面消灯",
        "ロック画面",
        "スリープ",
    )

    private val STRONG_LABEL_TOKENS = listOf(
        "lock screen",
        "lockscreen",
        "screen off",
        "screenoff",
        "screen lock",
        "screenlock",
        "turn off screen",
        "one tap lock",
        "画面オフ",
        "画面ロック",
        "画面消灯",
        "ロック画面",
    )

    private val STRONG_PACKAGE_TOKENS = listOf(
        "lockscreen",
        "screenoff",
        "screen.off",
        "screen_off",
        "screenlock",
        "screen.lock",
        "screen_lock",
        "turnoffscreen",
        "locknow",
        "offscreen",
    )

    private val EXCLUDED_PACKAGE_PREFIXES = listOf(
        "com.android.",
        "com.google.android.",
    )

    private val EXCLUDED_TOKENS = listOf(
        "paypay",
        "launcher",
        "ランチャー",
        "wallpaper",
        "壁紙",
        "applock",
        "app lock",
        "アプリロック",
        "vault",
        "calculator",
    )

    fun scoreLockScreenCandidate(label: String, packageName: String): Int {
        val normLabel = label.trim().lowercase(Locale.ROOT)
        val normPkg = packageName.trim().lowercase(Locale.ROOT)
        if (normPkg.isEmpty()) return 0

        if (EXCLUDED_PACKAGE_PREFIXES.any { normPkg.startsWith(it) }) return 0
        if (EXCLUDED_TOKENS.any { normPkg.contains(it) || normLabel.contains(it) }) return 0

        if (normLabel in EXACT_LABELS) return 100
        if (STRONG_LABEL_TOKENS.any { normLabel.contains(it) }) return 85
        if (STRONG_PACKAGE_TOKENS.any { normPkg.contains(it) }) return 75

        val labelHasLock = normLabel.contains("lock") || normLabel.contains("ロック")
        val labelHasScreenOrOff = normLabel.contains("screen") ||
            normLabel.contains("off") ||
            normLabel.contains("sleep") ||
            normLabel.contains("power") ||
            normLabel.contains("画面") ||
            normLabel.contains("オフ") ||
            normLabel.contains("消灯") ||
            normLabel.contains("電源")
        if (labelHasLock && labelHasScreenOrOff) return 60

        val pkgHasLock = normPkg.contains("lock")
        val pkgHasScreenOrOff = normPkg.contains("screen") ||
            normPkg.contains("off") ||
            normPkg.contains("sleep") ||
            normPkg.contains("power")
        if (pkgHasLock && pkgHasScreenOrOff) return 50

        return 0
    }

    fun findBestLockScreenApp(candidates: List<LockScreenCandidate>): LockScreenCandidate? {
        return candidates
            .map { candidate -> candidate to scoreLockScreenCandidate(candidate.label, candidate.packageName) }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<LockScreenCandidate, Int>> { it.second }
                    .thenBy { it.first.label.length }
                    .thenBy { it.first.packageName }
            )
            .firstOrNull()
            ?.first
    }

    fun queryLaunchableApps(context: Context): List<LockScreenCandidate> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        val seen = HashSet<String>()
        val result = ArrayList<LockScreenCandidate>(resolved.size)
        for (ri in resolved) {
            val activityInfo = ri.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            val cls = activityInfo.name ?: continue
            if (pkg == context.packageName) continue
            val key = "$pkg/$cls"
            if (!seen.add(key)) continue
            val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: pkg
            result += LockScreenCandidate(label = label, packageName = pkg, className = cls)
        }
        return result
    }

    fun launchComponent(context: Context, packageName: String, className: String): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(packageName, className)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchConfiguredOrAuto(context: Context): Boolean {
        val selected = runCatching { context.prefs.gestureLockScreenApp.getValue() }
            .getOrDefault(AUTO_KEY)
            .trim()
        if (selected.isNotEmpty() && selected != AUTO_KEY) {
            val component = ComponentName.unflattenFromString(selected)
            if (component != null && launchComponent(context, component.packageName, component.className)) {
                return true
            }
        }
        val best = findBestLockScreenApp(queryLaunchableApps(context)) ?: return false
        return launchComponent(context, best.packageName, best.className)
    }

    fun buildLockScreenAppEntriesMap(context: Context): Map<String, String> {
        val allApps = queryLaunchableApps(context)
        val best = findBestLockScreenApp(allApps)
        val autoBase = context.getString(R.string.lock_screen_app_auto)
        val entries = LinkedHashMap<String, String>()
        entries[AUTO_KEY] = if (best != null) "$autoBase (${best.label})" else autoBase

        val scored = allApps.map { it to scoreLockScreenCandidate(it.label, it.packageName) }
        val recommended = scored
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<LockScreenCandidate, Int>> { it.second }
                    .thenBy { it.first.label.lowercase(Locale.ROOT) }
            )
            .map { it.first }
        val others = scored
            .filter { (_, score) -> score == 0 }
            .map { it.first }
            .sortedBy { it.label.lowercase(Locale.ROOT) }

        val labelCounts = allApps.groupingBy { it.label }.eachCount()
        fun displayLabel(c: LockScreenCandidate): String =
            if ((labelCounts[c.label] ?: 0) > 1) "${c.label} (${c.packageName})" else c.label

        for (candidate in recommended) {
            entries[candidate.componentKey] = displayLabel(candidate)
        }
        for (candidate in others) {
            entries[candidate.componentKey] = displayLabel(candidate)
        }
        return entries
    }
}
