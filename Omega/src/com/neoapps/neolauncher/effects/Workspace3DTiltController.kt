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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import com.android.launcher3.LauncherState
import com.neoapps.neolauncher.NeoLauncher
import kotlin.math.abs

/**
 * SPB Shell 3D-inspired gyroscope/accelerometer 3D parallax tilt controller.
 * Applies a subtle, smoothly damped 3D perspective tilt to the workspace while the launcher
 * is active in [LauncherState.NORMAL], and streams live tilt deltas to any open [SpbCarousel3DView].
 */
class Workspace3DTiltController(
    private val launcher: NeoLauncher,
) : SensorEventListener {

    private val sensorManager: SensorManager? =
        launcher.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val accelSensor: Sensor? =
        if (rotationSensor == null) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } else {
            null
        }

    private var isRegistered = false
    private var isActive = false

    private var hasBaseline = false
    private var baselinePitch = 0f
    private var baselineRoll = 0f

    private var smoothPitch = 0f
    private var smoothRoll = 0f

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    /** Current normalized tilt in [-1, 1] along horizontal roll and vertical pitch. */
    @Volatile
    var currentRollNormalized: Float = 0f
        private set

    @Volatile
    var currentPitchNormalized: Float = 0f
        private set

    var onTiltUpdated: ((rollNorm: Float, pitchNorm: Float) -> Unit)? = null

    fun setActive(active: Boolean) {
        isActive = active
        updateRegistration()
    }

    fun refreshFromPreferences() {
        updateRegistration()
    }

    private fun updateRegistration() {
        val enabled = isActive && launcher.prefs.desktop3DGyroTilt.getValue()
        val sensor = rotationSensor ?: accelSensor
        if (enabled && sensor != null) {
            if (!isRegistered) {
                hasBaseline = false
                smoothPitch = 0f
                smoothRoll = 0f
                sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
                isRegistered = true
            }
        } else {
            if (isRegistered) {
                sensorManager?.unregisterListener(this)
                isRegistered = false
            }
            resetWorkspaceTilt()
        }
    }

    fun resetWorkspaceTilt() {
        smoothPitch = 0f
        smoothRoll = 0f
        currentRollNormalized = 0f
        currentPitchNormalized = 0f
        hasBaseline = false
        val workspace = launcher.workspace ?: return
        workspace.rotationX = 0f
        workspace.rotationY = 0f
        onTiltUpdated?.invoke(0f, 0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rawPitch: Float
        val rawRoll: Float

        if (event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR ||
            event.sensor.type == Sensor.TYPE_ROTATION_VECTOR
        ) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            remapForDisplayRotation(rotationMatrix, remappedMatrix)
            SensorManager.getOrientation(remappedMatrix, orientationAngles)
            rawPitch = orientationAngles[1]
            rawRoll = orientationAngles[2]
        } else if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            // Normalize gravity vector approximately into radians.
            val gx = (event.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
            val gy = (event.values[1] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
            rawRoll = -gx * 0.7f
            rawPitch = (gy - 0.55f) * 0.7f
        } else {
            return
        }

        if (!hasBaseline) {
            baselinePitch = rawPitch
            baselineRoll = rawRoll
            hasBaseline = true
            return
        }

        // Slowly drift baseline toward resting holding angle so user posture stays centered.
        baselinePitch += (rawPitch - baselinePitch) * BASELINE_DRIFT_ALPHA
        baselineRoll += (rawRoll - baselineRoll) * BASELINE_DRIFT_ALPHA

        val deltaPitch = (rawPitch - baselinePitch).coerceIn(-MAX_RADIANS, MAX_RADIANS)
        val deltaRoll = (rawRoll - baselineRoll).coerceIn(-MAX_RADIANS, MAX_RADIANS)

        smoothPitch += (deltaPitch - smoothPitch) * LOW_PASS_ALPHA
        smoothRoll += (deltaRoll - smoothRoll) * LOW_PASS_ALPHA

        val normRoll = (smoothRoll / MAX_RADIANS).coerceIn(-1f, 1f)
        val normPitch = (smoothPitch / MAX_RADIANS).coerceIn(-1f, 1f)
        currentRollNormalized = normRoll
        currentPitchNormalized = normPitch

        com.neoapps.neolauncher.liquid.LiquidGlassBackdropManager.updateTilt(
            normPitch * 6f,
            normRoll * 6f,
        )
        onTiltUpdated?.invoke(normRoll, normPitch)

        val workspace = launcher.workspace ?: return
        val hasFloatingView = com.android.launcher3.AbstractFloatingView.hasOpenView(
            launcher,
            com.android.launcher3.AbstractFloatingView.TYPE_ALL,
        )
        val inNormalState = launcher.isInState(LauncherState.NORMAL) &&
            !launcher.dragController.isDragging &&
            !hasFloatingView
        if (!inNormalState) {
            if (workspace.rotationX != 0f || workspace.rotationY != 0f) {
                workspace.rotationX = 0f
                workspace.rotationY = 0f
            }
            return
        }

        val intensity = launcher.prefs.desktop3DIntensity.getValue().coerceIn(0.3f, 1.5f)
        val density = workspace.resources.displayMetrics.density.coerceAtLeast(1f)
        val w = workspace.width.toFloat()
        if (w > 0f) {
            workspace.cameraDistance = w * 14f * density
            workspace.pivotX = w * 0.5f
            workspace.pivotY = workspace.height * 0.5f
        }

        val targetRotY = (normRoll * MAX_TILT_DEGREES * intensity).let {
            if (abs(it) < DEADZONE_DEGREES) 0f else it
        }
        val targetRotX = (-normPitch * MAX_TILT_DEGREES * 0.85f * intensity).let {
            if (abs(it) < DEADZONE_DEGREES) 0f else it
        }

        workspace.rotationY = targetRotY
        workspace.rotationX = targetRotX
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    private fun remapForDisplayRotation(inR: FloatArray, outR: FloatArray) {
        val rotation = try {
            launcher.display?.rotation ?: Surface.ROTATION_0
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
        when (rotation) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(
                inR, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, outR
            )

            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(
                inR, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, outR
            )

            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(
                inR, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, outR
            )

            else -> System.arraycopy(inR, 0, outR, 0, inR.size)
        }
    }

    companion object {
        private const val MAX_RADIANS = 0.42f // ~24 degrees of physical tilt
        private const val MAX_TILT_DEGREES = 5.5f
        private const val DEADZONE_DEGREES = 0.12f
        private const val LOW_PASS_ALPHA = 0.16f
        private const val BASELINE_DRIFT_ALPHA = 0.015f
    }
}
