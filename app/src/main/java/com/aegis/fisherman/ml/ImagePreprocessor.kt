package com.aegis.fisherman.ml

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Exact Android preprocessing implementation matching AEGIS FishGuard Python pipeline.
 *
 * Model contract (verified against fishguard_mobilenetv3.tflite):
 * - Input shape:  [1, 224, 224, 3] (NHWC)
 * - Input dtype:  FLOAT32
 * - Color order:  RGB
 * - Resize:       Bilinear stretch to 224x224
 * - Pixel range:  [0.0f, 255.0f] UNNORMALIZED
 *   (The .tflite model internally embeds Rescaling(scale=1/127.5, offset=-1.0),
 *    so external /255f or [-1, 1] normalization MUST NOT be applied.)
 */
object ImagePreprocessor {

    const val INPUT_WIDTH = 224
    const val INPUT_HEIGHT = 224
    const val INPUT_CHANNELS = 3
    const val FLOAT_BYTE_SIZE = 4
    const val EXPECTED_FLOAT_COUNT = INPUT_WIDTH * INPUT_HEIGHT * INPUT_CHANNELS
    const val EXPECTED_BYTE_SIZE = EXPECTED_FLOAT_COUNT * FLOAT_BYTE_SIZE

    /**
     * Preprocess an Android [Bitmap] into a flat NHWC RGB [FloatArray] in [0f, 255f]
     * for LiteRT [com.google.ai.edge.litert.CompiledModel] input buffers.
     */
    fun preprocessToFloatArray(bitmap: Bitmap): FloatArray {
        val pixels = extractResizedArgbPixels(bitmap)
        val output = FloatArray(EXPECTED_FLOAT_COUNT)
        var outIdx = 0
        for (pixel in pixels) {
            output[outIdx++] = ((pixel shr 16) and 0xFF).toFloat() // R
            output[outIdx++] = ((pixel shr 8) and 0xFF).toFloat()  // G
            output[outIdx++] = (pixel and 0xFF).toFloat()          // B
        }
        return output
    }

    /**
     * Preprocess an Android [Bitmap] into a direct native-order FLOAT32 [ByteBuffer]
     * for compatibility with TensorFlow Lite / InterpreterApi runtimes.
     */
    fun preprocessToByteBuffer(bitmap: Bitmap): ByteBuffer {
        val pixels = extractResizedArgbPixels(bitmap)
        val buffer = ByteBuffer.allocateDirect(EXPECTED_BYTE_SIZE)
            .order(ByteOrder.nativeOrder())
        for (pixel in pixels) {
            buffer.putFloat(((pixel shr 16) and 0xFF).toFloat()) // R
            buffer.putFloat(((pixel shr 8) and 0xFF).toFloat())  // G
            buffer.putFloat((pixel and 0xFF).toFloat())          // B
        }
        buffer.rewind()
        return buffer
    }

    private fun extractResizedArgbPixels(bitmap: Bitmap): IntArray {
        require(!bitmap.isRecycled) { "Input Bitmap has already been recycled." }
        require(bitmap.width > 0 && bitmap.height > 0) {
            "Input Bitmap must have positive width and height, got ${bitmap.width}x${bitmap.height}."
        }

        var workingCopy: Bitmap? = null
        val argbBitmap: Bitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            val copied = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalArgumentException("Failed to convert Bitmap config ${bitmap.config} to ARGB_8888.")
            workingCopy = copied
            copied
        }

        val scaledBitmap: Bitmap = if (
            argbBitmap.width == INPUT_WIDTH && argbBitmap.height == INPUT_HEIGHT
        ) {
            argbBitmap
        } else {
            Bitmap.createScaledBitmap(argbBitmap, INPUT_WIDTH, INPUT_HEIGHT, true)
        }

        try {
            val pixels = IntArray(INPUT_WIDTH * INPUT_HEIGHT)
            scaledBitmap.getPixels(
                pixels,
                0,
                INPUT_WIDTH,
                0,
                0,
                INPUT_WIDTH,
                INPUT_HEIGHT
            )
            return pixels
        } finally {
            if (scaledBitmap !== argbBitmap && scaledBitmap !== bitmap) {
                scaledBitmap.recycle()
            }
            if (workingCopy != null && workingCopy !== bitmap) {
                workingCopy.recycle()
            }
        }
    }
}
