package com.jdsalah.azanqibla.qibla

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

private const val DEFAULT_SENSOR_SMOOTHING = 0.97f

/**
 * Provides a [State] that reflects the device azimuth relative to magnetic north while the caller is in composition.
 * Returns `null` when the required rotation or fallback sensors are unavailable or permission is missing.
 *
 * @param sensorDelay Sensor delay used for registration. Defaults to [SensorManager.SENSOR_DELAY_GAME].
 */
@Composable
fun rememberCompassAzimuth(sensorDelay: Int = SensorManager.SENSOR_DELAY_GAME): State<Float?> {
    val context = LocalContext.current
    val azimuth = remember { mutableStateOf<Float?>(null) }

    DisposableEffect(context, sensorDelay) {
        val sensorManager = context.sensorManagerOrNull()
            ?: return@DisposableEffect onDispose {}

        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (rotationSensor == null && (accelerometer == null || magnetometer == null)) {
            azimuth.value = null
            return@DisposableEffect onDispose {}
        }

        val rotationMatrix = FloatArray(9)
        val orientationAngles = FloatArray(3)
        val accelerometerReading = FloatArray(3)
        val magnetometerReading = FloatArray(3)

        var hasAccelerometer = false
        var hasMagnetometer = false
        var hasRotationVector = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                    hasRotationVector = true
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    val azimuthDegrees = Math.toDegrees(orientationAngles[0].toDouble()).toFloat().normalizeDegrees()
                    val currentVal = azimuth.value
                    // Throttle jitter: only emit if change is at least 0.5 degrees
                    if (currentVal == null || kotlin.math.abs(bearingDifference(currentVal, azimuthDegrees)) >= 0.5f) {
                        azimuth.value = azimuthDegrees
                    }
                    return
                }

                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> {
                        event.values.copyIntoLowPass(accelerometerReading)
                        hasAccelerometer = true
                    }

                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        event.values.copyIntoLowPass(magnetometerReading)
                        hasMagnetometer = true
                    }
                }

                if (!hasRotationVector && hasAccelerometer && hasMagnetometer) {
                    val success = SensorManager.getRotationMatrix(
                        rotationMatrix,
                        null,
                        accelerometerReading,
                        magnetometerReading
                    )
                    if (success) {
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        val azimuthDegrees = Math.toDegrees(orientationAngles[0].toDouble()).toFloat().normalizeDegrees()
                        val currentVal = azimuth.value
                        if (currentVal == null || kotlin.math.abs(bearingDifference(currentVal, azimuthDegrees)) >= 0.5f) {
                            azimuth.value = azimuthDegrees
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }

        // Register every available stream at the same time. On some devices the
        // rotation-vector sensor never delivers events to the app; with the old
        // either/or registration the compass then stayed at "Pending" forever.
        // Whichever stream delivers first wins (rotation vector preferred).
        if (rotationSensor != null) {
            sensorManager.registerListener(listener, rotationSensor, sensorDelay)
        }
        if (accelerometer != null && magnetometer != null) {
            sensorManager.registerListener(listener, accelerometer, sensorDelay)
            sensorManager.registerListener(listener, magnetometer, sensorDelay)
        }

        onDispose {
            sensorManager.unregisterListener(listener)
        }
    }

    return azimuth
}

private fun Context.sensorManagerOrNull(): SensorManager? =
    getSystemService(Context.SENSOR_SERVICE) as? SensorManager

private fun FloatArray.copyIntoLowPass(destination: FloatArray, alpha: Float = DEFAULT_SENSOR_SMOOTHING) {
    for (index in indices) {
        destination[index] = alpha * destination[index] + (1f - alpha) * this[index]
    }
}
