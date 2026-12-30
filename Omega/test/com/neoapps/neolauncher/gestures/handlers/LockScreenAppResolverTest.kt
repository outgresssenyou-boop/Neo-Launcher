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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenAppResolverTest {

    @Test
    fun exactLockScreenAppWinsHighestScore() {
        val candidates = listOf(
            LockScreenCandidate("PayPay", "jp.ne.paypay.android.app", ".MainActivity"),
            LockScreenCandidate("App Lock", "com.example.applock", ".MainActivity"),
            LockScreenCandidate("One Tap Screen Off", "com.example.screenoff.pro", ".OffActivity"),
            LockScreenCandidate("Lock Screen", "com.olalab.lockscreen", ".LockActivity"),
        )
        val best = LockScreenAppResolver.findBestLockScreenApp(candidates)
        assertEquals("com.olalab.lockscreen", best?.packageName)
    }

    @Test
    fun japaneseScreenOffAppIsDetected() {
        val candidates = listOf(
            LockScreenCandidate("カメラ", "com.android.camera", ".Camera"),
            LockScreenCandidate("画面オフ", "jp.co.sample.turnoff", ".MainActivity"),
        )
        val best = LockScreenAppResolver.findBestLockScreenApp(candidates)
        assertEquals("jp.co.sample.turnoff", best?.packageName)
    }

    @Test
    fun packageOnlyLockScreenMatchWorksWhenLabelIsLocalized() {
        val score = LockScreenAppResolver.scoreLockScreenCandidate(
            label = "ワンタップ消灯",
            packageName = "com.example.lockscreen.lite",
        )
        assertTrue("Expected positive score for lockscreen package, got $score", score >= 75)
    }

    @Test
    fun excludedAppsNeverMatch() {
        assertEquals(0, LockScreenAppResolver.scoreLockScreenCandidate("AppLock", "com.domobile.applockwatcher"))
        assertEquals(0, LockScreenAppResolver.scoreLockScreenCandidate("Lock Screen Wallpaper", "com.example.wallpaper"))
        assertEquals(0, LockScreenAppResolver.scoreLockScreenCandidate("Lock Screen Launcher", "com.example.launcher"))
        assertEquals(0, LockScreenAppResolver.scoreLockScreenCandidate("Lock Screen", "com.android.systemui"))
        assertEquals(0, LockScreenAppResolver.scoreLockScreenCandidate("PayPay", "jp.ne.paypay.android.app"))

        val onlyExcluded = listOf(
            LockScreenCandidate("App Lock", "com.example.applock", ".Main"),
            LockScreenCandidate("Neo Launcher", "com.neoapps.neolauncher", ".Launcher"),
        )
        assertNull(LockScreenAppResolver.findBestLockScreenApp(onlyExcluded))
    }
}
