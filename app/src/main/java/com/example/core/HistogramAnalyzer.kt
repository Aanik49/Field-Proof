package com.example.core

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.data.HistogramData
import kotlin.math.max

/**
 * Lightweight zero-allocation real-time YUV_420_888 RGB + Luminance histogram analyzer.
 * Throttled to ~14 FPS to keep viewfinder fluid and battery impact minimal on job sites.
 */
class HistogramAnalyzer(
    private val onHistogramUpdated: (HistogramData) -> Unit
) : ImageAnalysis.Analyzer {

    private val bins = 48
    private val rCounts = IntArray(bins)
    private val gCounts = IntArray(bins)
    private val bCounts = IntArray(bins)
    private val yCounts = IntArray(bins)
    private var lastAnalyzedMs = 0L

    override fun analyze(image: ImageProxy) {
        val now = System.currentTimeMillis()
        if (now - lastAnalyzedMs < 70L) {
            image.close()
            return
        }
        lastAnalyzedMs = now

        try {
            val planes = image.planes
            if (planes.size < 3) return
            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]

            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer

            val width = image.width
            val height = image.height
            val yRowStride = yPlane.rowStride
            val yPixelStride = yPlane.pixelStride
            val uvRowStride = uPlane.rowStride
            val uvPixelStride = uPlane.pixelStride

            rCounts.fill(0)
            gCounts.fill(0)
            bCounts.fill(0)
            yCounts.fill(0)

            val stepX = max(4, width / 64)
            val stepY = max(4, height / 48)
            var totalSamples = 0
            var clippedHigh = 0
            var crushedLow = 0
            var lumaSum = 0L

            var row = 0
            while (row < height) {
                val yRowOffset = row * yRowStride
                val uvRowOffset = (row shr 1) * uvRowStride
                var col = 0
                while (col < width) {
                    val yIdx = yRowOffset + col * yPixelStride
                    val uvIdx = uvRowOffset + (col shr 1) * uvPixelStride
                    if (yIdx < yBuffer.limit() && uvIdx < uBuffer.limit() && uvIdx < vBuffer.limit()) {
                        val y = yBuffer.get(yIdx).toInt() and 0xFF
                        val u = (uBuffer.get(uvIdx).toInt() and 0xFF) - 128
                        val v = (vBuffer.get(uvIdx).toInt() and 0xFF) - 128

                        // Fast integer YUV -> RGB approximation
                        val r = (y + ((359 * v) shr 8)).coerceIn(0, 255)
                        val g = (y - ((88 * u + 183 * v) shr 8)).coerceIn(0, 255)
                        val b = (y + ((454 * u) shr 8)).coerceIn(0, 255)

                        rCounts[(r * bins) shr 8]++
                        gCounts[(g * bins) shr 8]++
                        bCounts[(b * bins) shr 8]++
                        yCounts[(y * bins) shr 8]++

                        if (y >= 248) clippedHigh++
                        if (y <= 8) crushedLow++
                        lumaSum += y
                        totalSamples++
                    }
                    col += stepX
                }
                row += stepY
            }

            if (totalSamples == 0) return

            var maxVal = 1
            for (i in 0 until bins) {
                if (rCounts[i] > maxVal) maxVal = rCounts[i]
                if (gCounts[i] > maxVal) maxVal = gCounts[i]
                if (bCounts[i] > maxVal) maxVal = bCounts[i]
                if (yCounts[i] > maxVal) maxVal = yCounts[i]
            }
            val scale = maxVal.toFloat()

            val rNorm = FloatArray(bins) { (rCounts[it] / scale).coerceIn(0f, 1f) }
            val gNorm = FloatArray(bins) { (gCounts[it] / scale).coerceIn(0f, 1f) }
            val bNorm = FloatArray(bins) { (bCounts[it] / scale).coerceIn(0f, 1f) }
            val yNorm = FloatArray(bins) { (yCounts[it] / scale).coerceIn(0f, 1f) }

            onHistogramUpdated(
                HistogramData(
                    red = rNorm,
                    green = gNorm,
                    blue = bNorm,
                    luma = yNorm,
                    clippedHighlightsPct = (clippedHigh * 100f) / totalSamples,
                    crushedShadowsPct = (crushedLow * 100f) / totalSamples,
                    meanLuma = (lumaSum.toFloat() / totalSamples) / 255f
                )
            )
        } catch (_: Exception) {
            // Skip malformed frame gracefully
        } finally {
            image.close()
        }
    }
}
