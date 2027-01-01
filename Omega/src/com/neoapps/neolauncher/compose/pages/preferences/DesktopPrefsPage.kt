/*
 * This file is part of Neo Launcher
 * Copyright (c) 2022   Neo Launcher Team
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

package com.neoapps.neolauncher.compose.pages.preferences

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.launcher3.R
import com.neoapps.neolauncher.compose.components.BaseDialog
import com.neoapps.neolauncher.compose.components.ViewWithActionBar
import com.neoapps.neolauncher.compose.components.preferences.GridSizePrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.IntSelectionPrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.PreferenceGroup
import com.neoapps.neolauncher.compose.components.preferences.StringMultiSelectionPrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.StringSelectionPrefDialogUI
import com.neoapps.neolauncher.liquid.LiquidGlassBackdropManager
import com.neoapps.neolauncher.liquid.LiquidWallpaperStore
import com.neoapps.neolauncher.preferences.GridSize
import com.neoapps.neolauncher.preferences.IntSelectionPref
import com.neoapps.neolauncher.preferences.StringMultiSelectionPref
import com.neoapps.neolauncher.preferences.StringSelectionPref
import com.neoapps.neolauncher.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DesktopPrefsPage() {
    val context = LocalContext.current
    val prefs = context.prefs
    val openDialog = remember { mutableStateOf(false) }
    var dialogPref by remember { mutableStateOf<Any?>(null) }
    val onPrefDialog = { pref: Any ->
        dialogPref = pref
        openDialog.value = true
    }

    val liquidGlassPrefs = listOf(
        prefs.liquidIconsEnabled,
        prefs.liquidFoldersEnabled,
        prefs.liquidMonoIcons,
        prefs.liquidGlassOpacity,
    )

    val iconPrefs = listOf(
        prefs.desktopIconScale,
        prefs.desktopHideAppLabels,
        prefs.desktopMultilineLabel,
        prefs.desktopLabelScale,
        prefs.desktopPopup,
    )

    val gridPrefs = listOf(
        prefs.desktopGridSize,
        prefs.desktopIconAddInstalled,
        prefs.desktopAllowFullWidthWidgets,
        //prefs.desktopWidgetCornerRadius
        prefs.desktopCycleScrolling
    )
    val effects3DPrefs = listOf(
        prefs.desktop3DEffect,
        prefs.desktop3DIntensity,
        prefs.desktop3DDepthShading,
        prefs.desktop3DGyroTilt,
        prefs.desktop3DCarouselReflection,
        prefs.desktop3DIndicatorCarousel
    )
    val htcSensePrefs = listOf(
        prefs.htcPlaceId,
        prefs.htcWidgetTransparency,
        prefs.htcTapEffect,
        prefs.htcUnlockEffect,
        prefs.htcPreviewEffect,
    )
    val otherPrefs = listOfNotNull(
        //prefs.desktopHideStatusBar,
        prefs.desktopAllowEmptyScreens,
        prefs.desktopLock
    )

    ViewWithActionBar(
        title = stringResource(R.string.title__general_desktop)
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            contentPadding = paddingValues,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            item {
                LiquidGlassWallpaperCard()
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_desktop_liquid_glass),
                    prefs = liquidGlassPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_drawer_icons),
                    prefs = iconPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_desktop_grid),
                    prefs = gridPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_desktop_3d_effects),
                    prefs = effects3DPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_desktop_htc_sense),
                    prefs = htcSensePrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.pref_category__others),
                    prefs = otherPrefs,
                    onPrefDialog = onPrefDialog
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        if (openDialog.value) {
            BaseDialog(openDialogCustom = openDialog) {
                when (dialogPref) {
                    is IntSelectionPref         -> IntSelectionPrefDialogUI(
                        pref = dialogPref as IntSelectionPref,
                        openDialogCustom = openDialog
                    )

                    is StringSelectionPref      -> StringSelectionPrefDialogUI(
                        pref = dialogPref as StringSelectionPref,
                        openDialogCustom = openDialog
                    )

                    is StringMultiSelectionPref -> StringMultiSelectionPrefDialogUI(
                        pref = dialogPref as StringMultiSelectionPref,
                        openDialogCustom = openDialog
                    )

                    is GridSize                 -> GridSizePrefDialogUI(
                        pref = dialogPref as GridSize,
                        openDialogCustom = openDialog
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassWallpaperCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var syncHomeWallpaper by remember { mutableStateOf(true) }
    var backdropTick by remember { mutableIntStateOf(LiquidGlassBackdropManager.generation) }

    DisposableEffect(Unit) {
        val listener = object : LiquidGlassBackdropManager.Listener {
            override fun onLiquidBackdropChanged() {
                backdropTick = LiquidGlassBackdropManager.generation
            }
        }
        LiquidGlassBackdropManager.addListener(listener)
        LiquidGlassBackdropManager.ensureLoadedAsync(context)
        onDispose { LiquidGlassBackdropManager.removeListener(listener) }
    }

    val sharpBitmap = remember(backdropTick) { LiquidGlassBackdropManager.sharpBitmap }
    val previewImage = remember(sharpBitmap) { sharpBitmap?.asImageBitmap() }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                LiquidWallpaperStore.importFromUri(
                    context = context,
                    uri = uri,
                    syncToHome = syncHomeWallpaper,
                )
            }
            if (bmp != null) {
                LiquidGlassBackdropManager.setWallpaperBitmap(bmp)
                Toast.makeText(
                    context,
                    context.getString(R.string.liquid_wallpaper_toast_imported),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                Toast.makeText(
                    context,
                    context.getString(R.string.liquid_wallpaper_toast_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val launchPicker = {
        runCatching {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { launchPicker() },
            ) {
                Box(
                    Modifier
                        .size(width = 50.dp, height = 72.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF1F3B66), Color(0xFF3E6B89), Color(0xFF6B4277)),
                            ),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (previewImage != null) {
                        Image(
                            bitmap = previewImage,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text("🖼", fontSize = 20.sp)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.liquid_wallpaper_card_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (sharpBitmap != null) {
                            stringResource(
                                R.string.liquid_wallpaper_status_active,
                                sharpBitmap.width,
                                sharpBitmap.height,
                            )
                        } else {
                            stringResource(R.string.liquid_wallpaper_status_missing)
                        },
                        color = if (sharpBitmap != null) {
                            Color(0xFF66BB6A)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { launchPicker() }) {
                            Text(stringResource(R.string.liquid_wallpaper_pick), fontSize = 13.sp)
                        }
                        if (sharpBitmap != null) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            LiquidWallpaperStore.clear(context)
                                        }
                                        LiquidGlassBackdropManager.setWallpaperBitmap(null)
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.liquid_wallpaper_toast_cleared),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                            ) {
                                Text(
                                    stringResource(R.string.liquid_wallpaper_clear),
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { syncHomeWallpaper = !syncHomeWallpaper }
                    .padding(top = 4.dp),
            ) {
                Checkbox(
                    checked = syncHomeWallpaper,
                    onCheckedChange = { syncHomeWallpaper = it },
                )
                Text(
                    text = stringResource(R.string.liquid_wallpaper_sync_home),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}