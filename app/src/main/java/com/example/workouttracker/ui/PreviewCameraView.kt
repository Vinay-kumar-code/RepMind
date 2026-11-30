package com.example.workouttracker.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.workouttracker.PoseClassifier
import com.example.workouttracker.WorkoutEngine
import java.util.concurrent.Executors

@SuppressLint("UnsafeOptInUsageError")
@Composable
fun PreviewCameraView(
    engine: WorkoutEngine,
    trackingEnabled: Boolean,
    modifier: Modifier = Modifier,
    performanceSettings: PerformanceSettings = PerformanceSettings(),
    showLandmarks: Boolean = false,
    cameraSelector: CameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember(context) { PreviewView(context) }
    val tracking by rememberUpdatedState(trackingEnabled)
    var landmarksState by remember { mutableStateOf<List<FloatArray>?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(engine, trackingEnabled) {
        if (!trackingEnabled) engine.interruptAdditionalTracking()
    }

    DisposableEffect(previewView, lifecycleOwner, engine, cameraSelector, performanceSettings) {
        val mainHandler = Handler(Looper.getMainLooper())
        val cameraExecutor = Executors.newSingleThreadExecutor()
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(performanceSettings.targetWidth, performanceSettings.targetHeight))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        var provider: ProcessCameraProvider? = null
        var classifier: PoseClassifier? = null
        var disposed = false
        cameraError = null
        landmarksState = null

        cameraExecutor.execute {
            try {
                val poseClassifier = PoseClassifier(context.applicationContext)
                classifier = poseClassifier
                providerFuture.addListener({
                    if (!disposed) {
                        try {
                            val cameraProvider = providerFuture.get()
                            provider = cameraProvider
                            var frames = 0
                            var lastFrameAt = 0L
                            val minInterval = 1000L / performanceSettings.maxFps.coerceAtLeast(1)
                            val frameSkip = performanceSettings.frameSkipModulo.coerceAtLeast(1)
                            analysis.setAnalyzer(cameraExecutor) { image ->
                                try {
                                    frames++
                                    val timestamp = SystemClock.elapsedRealtime()
                                    if (frames % frameSkip == 0 && timestamp - lastFrameAt >= minInterval) {
                                        lastFrameAt = timestamp
                                        val rotation = image.imageInfo.rotationDegrees
                                        val aspectRatio = if (rotation % 180 == 0) image.width.toFloat() / image.height
                                            else image.height.toFloat() / image.width
                                        val landmarks = poseClassifier.detectForVideo(
                                            image,
                                            timestamp,
                                            mirror = cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA
                                        )
                                        mainHandler.post {
                                            if (!disposed) {
                                                landmarksState = landmarks
                                                if (tracking) engine.updateFromLandmarks(landmarks, timestamp, aspectRatio)
                                            }
                                        }
                                    }
                                } catch (oom: OutOfMemoryError) {
                                    Log.e("PreviewCameraView", "Out of memory analyzing camera frame", oom)
                                } finally {
                                    image.close()
                                }
                            }
                            cameraProvider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, analysis)
                        } catch (error: Exception) {
                            Log.e("PreviewCameraView", "Camera binding failed", error)
                            cameraError = "Camera unavailable. Try switching cameras."
                        }
                    }
                }, ContextCompat.getMainExecutor(context))
            } catch (error: Exception) {
                Log.e("PreviewCameraView", "Pose model setup failed", error)
                mainHandler.post {
                    if (!disposed) cameraError = "Pose tracking couldn’t start."
                }
            }
        }

        onDispose {
            disposed = true
            engine.interruptAdditionalTracking()
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            cameraExecutor.execute { classifier?.close() }
            cameraExecutor.shutdown()
        }
    }

    Box(modifier = modifier) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        if (showLandmarks) {
            PoseOverlay(
                landmarks = landmarksState,
                feedback = engine.getLastFeedback(),
                modifier = Modifier.fillMaxSize()
            )
        }
        cameraError?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
            )
        }
    }
}

data class PerformanceSettings(
    val frameSkipModulo: Int = 2,
    val maxFps: Int = 30,
    val targetWidth: Int = 640,
    val targetHeight: Int = 480,
    val showLandmarks: Boolean = false
)
