package com.example.workouttracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult

/**
 * PoseClassifier: synchronous per-frame pose landmark inference using MediaPipe PoseLandmarker.
 * Place the model file pose_landmarker_full.task inside app/src/main/assets/.
 */
class PoseClassifier(context: Context) {
    private val landmarker: PoseLandmarker
    private val yuvConverter = YuvToRgbConverter()

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("pose_landmarker_full.task")
            .build()

        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO) // allows detectForVideo
            .build()

        landmarker = PoseLandmarker.createFromOptions(context, options)
    }

    /**
     * Returns first detected pose landmarks as float[ x, y, visibility ].
     */
    fun detectForVideo(imageProxy: ImageProxy, timestampMs: Long, mirror: Boolean): List<FloatArray>? {
        return try {
            val bitmap = imageProxyToBitmapCorrected(imageProxy, mirror)
            try {
                val mpImage = BitmapImageBuilder(bitmap).build()
                try {
                    val result: PoseLandmarkerResult = landmarker.detectForVideo(mpImage, timestampMs)
                    result.landmarks().firstOrNull()?.map { lm ->
                        floatArrayOf(lm.x(), lm.y(), lm.visibility().orElse(0f))
                    }
                } finally {
                    mpImage.close()
                }
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            Log.e("PoseClassifier", "Detection failed", e)
            null
        }
    }

    private fun imageProxyToBitmapCorrected(imageProxy: ImageProxy, mirror: Boolean): Bitmap {
        val width = imageProxy.width
        val height = imageProxy.height
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var corrected: Bitmap? = null
        try {
            yuvConverter.yuvToRgb(imageProxy, bitmap)
            val matrix = Matrix().apply {
                postRotate(imageProxy.imageInfo.rotationDegrees.toFloat())
                if (mirror) postScale(-1f, 1f)
            }
            return Bitmap.createBitmap(bitmap, 0, 0, width, height, matrix, true).also {
                corrected = it
            }
        } finally {
            if (corrected !== bitmap) bitmap.recycle()
        }
    }

    fun close() { landmarker.close() }
}
