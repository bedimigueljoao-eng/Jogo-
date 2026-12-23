package com.example.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt

enum class TrackingSource {
    ROTATION_VECTOR,
    GAME_ROTATION_VECTOR,
    ACCEL_GYRO_FUSION,
    MANUAL_FALLBACK,
}

data class OrientationState(
    val yawDeg: Float = 0f,     // -180..180 relative to calibrated forward
    val pitchDeg: Float = 0f,   // -80..80 (positive = looking up)
    val rollDeg: Float = 0f,
    val source: TrackingSource = TrackingSource.MANUAL_FALLBACK,
    val hasHardwareSensor: Boolean = false,
)

/**
 * Tracks 360-degree device orientation using Sensor.TYPE_ROTATION_VECTOR as primary,
 * falling back to TYPE_GAME_ROTATION_VECTOR, then accelerometer + gyroscope complementary fusion.
 */
class OrientationTracker(
    private val context: Context,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    private val rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gameRotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscopeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var activeSource = TrackingSource.MANUAL_FALLBACK
    private var isStarted = false

    // Raw & smoothed values (degrees)
    @Volatile
    private var rawYawDeg = 0f
    @Volatile
    private var rawPitchDeg = 0f
    @Volatile
    private var rawRollDeg = 0f

    @Volatile
    private var yawOffsetDeg = 0f
    @Volatile
    private var hasReceivedFirstReading = false

    // Manual drag offsets when device has no orientation sensors (e.g. emulator testing)
    @Volatile
    private var manualYawDeg = 0f
    @Volatile
    private var manualPitchDeg = 0f

    private var smoothedYawDeg = 0f
    private var smoothedPitchDeg = 0f
    private var smoothedRollDeg = 0f

    // Accel + Gyro fallback fusion state
    private var lastGyroTimestampNs = 0L
    private var fusedYawRad = 0f
    private var fusedPitchRad = 0f
    private var accelPitchRad = 0f
    private var accelRollRad = 0f
    private var hasAccelSample = false

    val source: TrackingSource
        get() = activeSource

    fun start() {
        if (isStarted) return
        isStarted = true
        lastGyroTimestampNs = 0L

        when {
            rotationVectorSensor != null -> {
                activeSource = TrackingSource.ROTATION_VECTOR
                sensorManager.registerListener(
                    this,
                    rotationVectorSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
            }
            gameRotationSensor != null -> {
                activeSource = TrackingSource.GAME_ROTATION_VECTOR
                sensorManager.registerListener(
                    this,
                    gameRotationSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
            }
            accelerometerSensor != null && gyroscopeSensor != null -> {
                activeSource = TrackingSource.ACCEL_GYRO_FUSION
                sensorManager.registerListener(
                    this,
                    accelerometerSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
                sensorManager.registerListener(
                    this,
                    gyroscopeSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
            }
            else -> {
                activeSource = TrackingSource.MANUAL_FALLBACK
            }
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        sensorManager.unregisterListener(this)
    }

    fun recenter() {
        if (activeSource == TrackingSource.MANUAL_FALLBACK || !hasReceivedFirstReading) {
            manualYawDeg = 0f
            manualPitchDeg = 0f
            smoothedYawDeg = 0f
            smoothedPitchDeg = 0f
        } else {
            yawOffsetDeg = rawYawDeg
            smoothedYawDeg = 0f
        }
    }

    /**
     * Allows touch-pan fallback on devices/emulators without physical motion sensors.
     */
    fun applyManualDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        manualYawDeg = wrapAngleDeg(manualYawDeg + deltaYawDeg)
        manualPitchDeg = (manualPitchDeg + deltaPitchDeg).coerceIn(-65f, 65f)
    }

    fun getCurrentState(): OrientationState {
        val targetYaw: Float
        val targetPitch: Float
        val targetRoll: Float

        if (activeSource == TrackingSource.MANUAL_FALLBACK || !hasReceivedFirstReading) {
            targetYaw = manualYawDeg
            targetPitch = manualPitchDeg
            targetRoll = 0f
        } else {
            targetYaw = wrapAngleDeg(rawYawDeg - yawOffsetDeg + manualYawDeg)
            targetPitch = (rawPitchDeg + manualPitchDeg).coerceIn(-75f, 75f)
            targetRoll = rawRollDeg
        }

        // Smooth circular interpolation for yaw to eliminate sensor jitter
        val yawDelta = wrapAngleDeg(targetYaw - smoothedYawDeg)
        val alpha = 0.28f
        smoothedYawDeg = wrapAngleDeg(smoothedYawDeg + yawDelta * alpha)
        smoothedPitchDeg += (targetPitch - smoothedPitchDeg) * alpha
        smoothedRollDeg += (targetRoll - smoothedRollDeg) * alpha

        return OrientationState(
            yawDeg = smoothedYawDeg,
            pitchDeg = smoothedPitchDeg,
            rollDeg = smoothedRollDeg,
            source = activeSource,
            hasHardwareSensor = hasReceivedFirstReading && activeSource != TrackingSource.MANUAL_FALLBACK,
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                remapForCameraView(rotationMatrix)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val norm = sqrt(ax * ax + ay * ay + az * az)
                if (norm > 0.1f) {
                    val nx = ax / norm
                    val ny = ay / norm
                    val nz = az / norm
                    // In portrait upright holding position: gravity pulls along +Y (ny ~ 1)
                    // Tilting phone up makes nz negative (back camera points skyward)
                    accelPitchRad = atan2(-nz, sqrt(nx * nx + ny * ny))
                    accelRollRad = atan2(nx, ny)
                    if (!hasAccelSample) {
                        fusedPitchRad = accelPitchRad
                        hasAccelSample = true
                    }
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (lastGyroTimestampNs != 0L) {
                    val dt = (event.timestamp - lastGyroTimestampNs) * 1e-9f
                    if (dt in 0f..0.2f) {
                        // Device portrait: rotation around Y axis changes yaw, X axis changes pitch
                        val gyroPitchRate = event.values[0]
                        val gyroYawRate = -event.values[1]

                        fusedYawRad += gyroYawRate * dt
                        fusedPitchRad += gyroPitchRate * dt

                        // Complementary filter keeps pitch anchored to gravity
                        if (hasAccelSample) {
                            fusedPitchRad = 0.96f * fusedPitchRad + 0.04f * accelPitchRad
                        }

                        rawYawDeg = wrapAngleDeg((fusedYawRad * 180f / PI).toFloat())
                        rawPitchDeg = (fusedPitchRad * 180f / PI).toFloat().coerceIn(-75f, 75f)
                        rawRollDeg = (accelRollRad * 180f / PI).toFloat().coerceIn(-45f, 45f)

                        if (!hasReceivedFirstReading) {
                            yawOffsetDeg = rawYawDeg
                            hasReceivedFirstReading = true
                        }
                    }
                }
                lastGyroTimestampNs = event.timestamp
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    private fun remapForCameraView(inputMatrix: FloatArray) {
        val displayRotation = displayManager
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.rotation ?: Surface.ROTATION_0

        // Remap so the device's back camera (-Z axis) acts as forward aiming axis
        val (axisX, axisY) = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Z to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Z
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Z to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Z
        }

        if (SensorManager.remapCoordinateSystem(inputMatrix, axisX, axisY, remappedMatrix)) {
            SensorManager.getOrientation(remappedMatrix, orientationAngles)
            val azimuthDeg = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
            // Negate pitch so pointing the camera upward gives positive pitchDeg
            val pitchDeg = (-Math.toDegrees(orientationAngles[1].toDouble())).toFloat()
            val rollDeg = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()

            rawYawDeg = wrapAngleDeg(azimuthDeg)
            rawPitchDeg = pitchDeg.coerceIn(-75f, 75f)
            rawRollDeg = rollDeg.coerceIn(-60f, 60f)

            if (!hasReceivedFirstReading) {
                yawOffsetDeg = rawYawDeg
                hasReceivedFirstReading = true
            }
        }
    }

    companion object {
        fun wrapAngleDeg(angle: Float): Float {
            var a = angle % 360f
            if (a > 180f) a -= 360f
            if (a < -180f) a += 360f
            return a
        }
    }
}
