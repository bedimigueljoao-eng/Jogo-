package com.example.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

enum class TrackingSource {
    ROTATION_VECTOR,
    ACCEL_MAGNETOMETER,
    UNAVAILABLE,
}

data class OrientationState(
    val azimuthDeg: Float = 0f, // 0..360 true compass heading
    val pitchDeg: Float = 0f,   // -85..85 (positive = pointing camera upward)
    val rollDeg: Float = 0f,
    val source: TrackingSource = TrackingSource.UNAVAILABLE,
    val hasHardwareSensor: Boolean = false,
)

/**
 * Pure sensor-based portrait orientation tracker for real camera aiming.
 * Primary: TYPE_ROTATION_VECTOR.
 * Fallback: TYPE_ACCELEROMETER + TYPE_MAGNETIC_FIELD.
 * Always remaps with (AXIS_X, AXIS_Z) for upright portrait forward camera aiming
 * and applies circular low-pass smoothing to eliminate tremor.
 */
class OrientationTracker(
    context: Context,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private val inclinationMatrix = FloatArray(9)

    private val lastAccel = FloatArray(3)
    private val lastMag = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false

    private var activeSource = TrackingSource.UNAVAILABLE
    private var isStarted = false

    @Volatile
    private var rawAzimuthDeg = 0f
    @Volatile
    private var rawPitchDeg = 0f
    @Volatile
    private var rawRollDeg = 0f
    @Volatile
    private var hasFirstReading = false

    // Low-pass filtered output
    private var smoothedAzimuthDeg = 0f
    private var smoothedPitchDeg = 0f
    private var smoothedRollDeg = 0f

    fun start() {
        if (isStarted) return
        isStarted = true

        when {
            rotationVectorSensor != null -> {
                activeSource = TrackingSource.ROTATION_VECTOR
                sensorManager.registerListener(
                    this,
                    rotationVectorSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
            }
            accelerometerSensor != null && magnetometerSensor != null -> {
                activeSource = TrackingSource.ACCEL_MAGNETOMETER
                sensorManager.registerListener(
                    this,
                    accelerometerSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
                sensorManager.registerListener(
                    this,
                    magnetometerSensor,
                    SensorManager.SENSOR_DELAY_GAME,
                )
            }
            else -> {
                activeSource = TrackingSource.UNAVAILABLE
            }
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        sensorManager.unregisterListener(this)
    }

    fun getCurrentState(): OrientationState {
        if (hasFirstReading) {
            val azDelta = normalizeAngleSigned(rawAzimuthDeg - smoothedAzimuthDeg)
            val alpha = 0.22f
            smoothedAzimuthDeg = normalizeAzimuth360(smoothedAzimuthDeg + azDelta * alpha)
            smoothedPitchDeg += (rawPitchDeg - smoothedPitchDeg) * alpha
            smoothedRollDeg += (rawRollDeg - smoothedRollDeg) * alpha
        }

        return OrientationState(
            azimuthDeg = smoothedAzimuthDeg,
            pitchDeg = smoothedPitchDeg,
            rollDeg = smoothedRollDeg,
            source = activeSource,
            hasHardwareSensor = hasFirstReading && activeSource != TrackingSource.UNAVAILABLE,
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                computePortraitOrientation(rotationMatrix)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                // Smooth raw accelerometer vector
                val a = 0.25f
                if (!hasAccel) {
                    System.arraycopy(event.values, 0, lastAccel, 0, 3)
                    hasAccel = true
                } else {
                    lastAccel[0] += (event.values[0] - lastAccel[0]) * a
                    lastAccel[1] += (event.values[1] - lastAccel[1]) * a
                    lastAccel[2] += (event.values[2] - lastAccel[2]) * a
                }
                if (hasMag && SensorManager.getRotationMatrix(rotationMatrix, inclinationMatrix, lastAccel, lastMag)) {
                    computePortraitOrientation(rotationMatrix)
                }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                val a = 0.25f
                if (!hasMag) {
                    System.arraycopy(event.values, 0, lastMag, 0, 3)
                    hasMag = true
                } else {
                    lastMag[0] += (event.values[0] - lastMag[0]) * a
                    lastMag[1] += (event.values[1] - lastMag[1]) * a
                    lastMag[2] += (event.values[2] - lastMag[2]) * a
                }
                if (hasAccel && SensorManager.getRotationMatrix(rotationMatrix, inclinationMatrix, lastAccel, lastMag)) {
                    computePortraitOrientation(rotationMatrix)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    private fun computePortraitOrientation(inputMatrix: FloatArray) {
        // Upright portrait remapping: Y axis points straight out the rear camera (-Z),
        // giving true compass North=0° clockwise and positive pitch when tilting upward.
        val ok = SensorManager.remapCoordinateSystem(
            inputMatrix,
            SensorManager.AXIS_X,
            SensorManager.AXIS_MINUS_Z,
            remappedMatrix,
        )
        if (!ok) return

        SensorManager.getOrientation(remappedMatrix, orientationAngles)
        val azDeg = normalizeAzimuth360(Math.toDegrees(orientationAngles[0].toDouble()).toFloat())
        // Positive pitch = pointing camera upward toward sky
        val pitchDeg = (-Math.toDegrees(orientationAngles[1].toDouble())).toFloat().coerceIn(-85f, 85f)
        val rollDeg = Math.toDegrees(orientationAngles[2].toDouble()).toFloat().coerceIn(-65f, 65f)

        rawAzimuthDeg = azDeg
        rawPitchDeg = pitchDeg
        rawRollDeg = rollDeg

        if (!hasFirstReading) {
            smoothedAzimuthDeg = azDeg
            smoothedPitchDeg = pitchDeg
            smoothedRollDeg = rollDeg
            hasFirstReading = true
        }
    }

    companion object {
        /** Normalizes any angle into -180..+180 degrees. */
        fun normalizeAngleSigned(angleDeg: Float): Float {
            var a = angleDeg % 360f
            if (a > 180f) a -= 360f
            if (a < -180f) a += 360f
            return a
        }

        /** Normalizes any angle into 0..360 compass heading degrees. */
        fun normalizeAzimuth360(angleDeg: Float): Float {
            var a = angleDeg % 360f
            if (a < 0f) a += 360f
            return a
        }
    }
}
