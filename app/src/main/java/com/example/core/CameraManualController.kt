package com.example.core

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.ImageCapture
import com.example.data.CameraManualSettings
import com.example.data.WhiteBalancePreset
import kotlin.math.ln
import kotlin.math.pow

/**
 * Hardware Camera2Interop controller for manual ISO, shutter speed, EV compensation,
 * Kelvin-calibrated white balance gains, and RAW/DNG capability inspection.
 */
object CameraManualController {

    private const val TAG = "CameraManualController"

    @OptIn(ExperimentalCamera2Interop::class)
    fun inspectCapabilities(
        camera: Camera,
        current: CameraManualSettings
    ): CameraManualSettings {
        return try {
            val info2 = Camera2CameraInfo.from(camera.cameraInfo)
            val isoRange = info2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val expRange = info2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val capabilities = info2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?: IntArray(0)
            val evState = camera.cameraInfo.exposureState

            val manualSensor = capabilities.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
            )
            val imageCapCaps = ImageCapture.getImageCaptureCapabilities(camera.cameraInfo)
            val rawFormats = imageCapCaps.supportedOutputFormats
            val supportsRaw = rawFormats.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG) ||
                rawFormats.contains(ImageCapture.OUTPUT_FORMAT_RAW)

            val minIso = isoRange?.lower ?: 50
            val maxIso = (isoRange?.upper ?: 3200).coerceAtMost(12800)
            val minExp = (expRange?.lower ?: 125_000L).coerceAtLeast(100_000L)
            val maxExp = (expRange?.upper ?: 500_000_000L).coerceAtMost(2_000_000_000L)

            val evRange = evState.exposureCompensationRange
            val evStep = evState.exposureCompensationStep.toFloat().takeIf { it > 0f } ?: 0.33f

            current.copy(
                minIso = minIso,
                maxIso = maxIso,
                iso = current.iso.coerceIn(minIso, maxIso),
                minShutterNanos = minExp,
                maxShutterNanos = maxExp,
                shutterNanos = current.shutterNanos.coerceIn(minExp, maxExp),
                minEvIndex = evRange.lower,
                maxEvIndex = evRange.upper,
                evIndex = current.evIndex.coerceIn(evRange.lower, evRange.upper),
                evStep = evStep,
                manualSensorSupported = manualSensor,
                rawSupportedByHardware = supportsRaw
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query camera capabilities", e)
            current
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun applySettings(camera: Camera, settings: CameraManualSettings) {
        try {
            val camera2Control = Camera2CameraControl.from(camera.cameraControl)
            val builder = CaptureRequestOptions.Builder()

            // Exposure control: Manual (ISO + Shutter) vs Auto + EV compensation
            if (settings.manualExposureEnabled && settings.manualSensorSupported) {
                builder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_OFF
                )
                builder.setCaptureRequestOption(
                    CaptureRequest.SENSOR_SENSITIVITY,
                    settings.iso.coerceIn(settings.minIso, settings.maxIso)
                )
                builder.setCaptureRequestOption(
                    CaptureRequest.SENSOR_EXPOSURE_TIME,
                    settings.shutterNanos.coerceIn(settings.minShutterNanos, settings.maxShutterNanos)
                )
            } else {
                builder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_ON
                )
                if (camera.cameraInfo.exposureState.isExposureCompensationSupported) {
                    val clampedEv = settings.evIndex.coerceIn(settings.minEvIndex, settings.maxEvIndex)
                    camera.cameraControl.setExposureCompensationIndex(clampedEv)
                }
            }

            // White balance control: Auto, Hardware Preset, or Manual Kelvin RggbChannelVector
            when (settings.whiteBalancePreset) {
                WhiteBalancePreset.AUTO -> {
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_AUTO
                    )
                    builder.setCaptureRequestOption(
                        CaptureRequest.COLOR_CORRECTION_MODE,
                        CaptureRequest.COLOR_CORRECTION_MODE_FAST
                    )
                }
                WhiteBalancePreset.TUNGSTEN -> {
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
                    )
                }
                WhiteBalancePreset.FLUORESCENT -> {
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
                    )
                }
                WhiteBalancePreset.DAYLIGHT -> {
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
                    )
                }
                WhiteBalancePreset.CLOUDY -> {
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                    )
                }
                WhiteBalancePreset.SHADE -> {
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_SHADE
                    )
                }
                WhiteBalancePreset.CUSTOM -> {
                    val gains = kelvinToRggbGains(settings.whiteBalanceKelvin)
                    builder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_OFF
                    )
                    builder.setCaptureRequestOption(
                        CaptureRequest.COLOR_CORRECTION_MODE,
                        CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
                    )
                    builder.setCaptureRequestOption(
                        CaptureRequest.COLOR_CORRECTION_GAINS,
                        gains
                    )
                }
            }

            camera2Control.setCaptureRequestOptions(builder.build())
        } catch (e: Exception) {
            Log.w(TAG, "Error applying Camera2 manual options", e)
        }
    }

    /**
     * Converts color temperature in Kelvin (2000K-10000K) to camera sensor RGGB gains.
     */
    fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
        val temp = (kelvin.coerceIn(2000, 10000)) / 100.0
        val red: Double
        val green: Double
        val blue: Double

        if (temp <= 66.0) {
            red = 255.0
            green = (99.4708025861 * ln(temp) - 161.1195681661).coerceIn(0.0, 255.0)
            blue = if (temp <= 19.0) {
                0.0
            } else {
                (138.5177312231 * ln(temp - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
            }
        } else {
            red = (329.698727446 * (temp - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
            green = (288.1221695283 * (temp - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
            blue = 255.0
        }

        // Convert illuminant RGB to reciprocal sensor balance gains normalized around green
        val gNorm = (green / 255.0).coerceAtLeast(0.25)
        val rGain = ((red / 255.0) / gNorm).toFloat().coerceIn(0.7f, 3.0f)
        val bGain = ((blue / 255.0) / gNorm).toFloat().coerceIn(0.7f, 3.0f)
        return RggbChannelVector(rGain, 1.0f, 1.0f, bGain)
    }
}
