package com.gapp.proxy.ui.scanner

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

class ZxingQrAnalyzer(
    private val onResult: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    private val readerLock = Any()
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
    }

    override fun analyze(image: ImageProxy) {
        try {
            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0 || image.planes.isEmpty()) return
            val yPlane = image.planes[0]
            val luminance = extractLuminance(yPlane, width, height)
            val source = PlanarYUVLuminanceSource(
                luminance,
                width,
                height,
                0,
                0,
                width,
                height,
                false,
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val decoded = synchronized(readerLock) {
                try {
                    reader.decodeWithState(bitmap)
                } finally {
                    reader.reset()
                }
            }
            onResult(decoded.text)
        } catch (_: ReaderException) {
        } catch (_: IllegalArgumentException) {
        } finally {
            image.close()
        }
    }

    private fun extractLuminance(
        plane: ImageProxy.PlaneProxy,
        width: Int,
        height: Int,
    ): ByteArray {
        val buffer = plane.buffer.duplicate()
        buffer.rewind()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val data = ByteArray(width * height)
        val limit = buffer.limit()
        if (pixelStride == 1 && rowStride == width) {
            val count = minOf(limit, data.size)
            buffer.get(data, 0, count)
            return data
        }
        for (row in 0 until height) {
            val rowStart = row * rowStride
            if (rowStart >= limit) break
            val dataRowStart = row * width
            for (column in 0 until width) {
                val index = rowStart + column * pixelStride
                if (index >= limit) break
                data[dataRowStart + column] = buffer.get(index)
            }
        }
        return data
    }
}
