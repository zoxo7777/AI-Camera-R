package com.zoxo7777.camerar.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Log
import android.util.Range
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.zoxo7777.camerar.CaptureMode
import com.zoxo7777.camerar.FlashMode
import com.zoxo7777.camerar.FrameAspect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class BindResult(
    val zoomMin: Float,
    val zoomMax: Float,
    val exposureMin: Int,
    val exposureMax: Int,
    val videoFellBackTo30: Boolean = false
)

@OptIn(ExperimentalCamera2Interop::class)
class CameraController(
    private val context: Context,
    private val owner: LifecycleOwner
) {

    private val executor = ContextCompat.getMainExecutor(context)
    private var provider: ProcessCameraProvider? = null

    var previewView: PreviewView? = null
    var camera: Camera? = null
        private set

    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    var onError: ((String) -> Unit)? = null

    suspend fun bind(
        mode: CaptureMode,
        front: Boolean,
        aspect: FrameAspect,
        quality: Quality,
        fps: Int,
        stabilize: Boolean,
        flash: FlashMode,
        lensId: String? = null
    ): BindResult? = withContext(Dispatchers.Main.immediate) {
        val previewSurface = previewView ?: return@withContext null
        val cameraProvider = provider ?: run {
            val instance = withContext(Dispatchers.IO) {
                runCatching { ProcessCameraProvider.getInstance(context).get() }.getOrNull()
            } ?: run {
                onError?.invoke("Camera provider unavailable")
                return@withContext null
            }
            provider = instance
            instance
        }

        cameraProvider.unbindAll()
        recording = null
        imageCapture = null
        videoCapture = null
        camera = null

        val selector = cameraSelector(front, lensId)
        val tuning = captureTuning(front, lensId)
        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector(aspect))
            .build()
        preview.setSurfaceProvider(previewSurface.surfaceProvider)

        var videoFellBack = false

        try {
            when (mode) {
                CaptureMode.VIDEO -> {
                    fun makePreview(): Preview = Preview.Builder()
                        .setResolutionSelector(resolutionSelector(aspect))
                        .build()
                        .also { it.setSurfaceProvider(previewSurface.surfaceProvider) }

                    fun makeCapture(targetFps: Int?): VideoCapture<Recorder> {
                        val recorder = Recorder.Builder()
                            .setQualitySelector(
                                QualitySelector.fromOrderedList(
                                    listOf(quality),
                                    FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)
                                )
                            )
                            .setTargetVideoEncodingBitRate(
                                if (quality == Quality.UHD) 48_000_000 else 24_000_000
                            )
                            .build()
                        val builder = VideoCapture.Builder(recorder)
                        if (targetFps != null) {
                            builder.setTargetFrameRate(Range(targetFps, targetFps))
                        }
                        if (stabilize) {
                            builder.setVideoStabilizationEnabled(true)
                        }
                        return builder.build()
                    }

                    val primary = makeCapture(if (fps >= 60) 60 else null)
                    videoCapture = primary
                    camera = try {
                        cameraProvider.bindToLifecycle(owner, selector, preview, primary)
                    } catch (first: Exception) {
                        // A few HALs reject an explicit frame-rate range even when the
                        // encoder advertises it. Retry at the default rate and say so.
                        videoFellBack = fps >= 60
                        Log.w("CameraR", "60 fps bind rejected, falling back to default", first)
                        cameraProvider.unbindAll()
                        val retryPreview = makePreview()
                        val retryCapture = makeCapture(null)
                        videoCapture = retryCapture
                        cameraProvider.bindToLifecycle(owner, selector, retryPreview, retryCapture)
                    }
                }

                CaptureMode.PHOTO, CaptureMode.NIGHT, CaptureMode.PRO -> {
                    fun buildCapture(preferHighResolution: Boolean): ImageCapture {
                        val builder = ImageCapture.Builder()
                            .setCaptureMode(
                                if (mode == CaptureMode.PRO) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                                else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                            )
                            .setFlashMode(flash.toCameraX())
                        val maxSize = if (preferHighResolution) Capabilities.maxJpegSize(context) else null
                        if (maxSize != null) {
                            builder.setResolutionSelector(
                                ResolutionSelector.Builder()
                                    .setAllowedResolutionMode(
                                        ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                                    )
                                    .setAspectRatioStrategy(
                                        AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                                    )
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            maxSize,
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                        )
                                    )
                                    .build()
                            )
                        } else {
                            builder.setResolutionSelector(resolutionSelector(aspect))
                        }
                        applyCaptureTuning(builder, tuning)
                        return builder.build()
                    }

                    val primary = buildCapture(mode == CaptureMode.PRO)
                    imageCapture = primary
                    camera = try {
                        cameraProvider.bindToLifecycle(owner, selector, preview, primary)
                    } catch (first: Exception) {
                        if (mode != CaptureMode.PRO) throw first
                        // High-resolution stream rejected by the HAL: fall back to the
                        // normal still pipeline rather than leaving a black screen.
                        cameraProvider.unbindAll()
                        val retryPreview = Preview.Builder()
                            .setResolutionSelector(resolutionSelector(aspect))
                            .build()
                            .also { it.setSurfaceProvider(previewSurface.surfaceProvider) }
                        val retryCapture = buildCapture(false)
                        imageCapture = retryCapture
                        cameraProvider.bindToLifecycle(owner, selector, retryPreview, retryCapture)
                    }
                }
            }
        } catch (e: Exception) {
            onError?.invoke("Could not start camera: ${e.message}")
            return@withContext null
        }

        val zoomState = camera?.cameraInfo?.zoomState?.value
        val exposureState = camera?.cameraInfo?.exposureState
        BindResult(
            zoomMin = zoomState?.minZoomRatio ?: 1f,
            zoomMax = zoomState?.maxZoomRatio ?: 1f,
            exposureMin = exposureState?.exposureCompensationRange?.lower ?: 0,
            exposureMax = exposureState?.exposureCompensationRange?.upper ?: 0,
            videoFellBackTo30 = videoFellBack
        )
    }

    private fun resolutionSelector(aspect: FrameAspect): ResolutionSelector {
        // 1:1 and 21:9 are cropped from a 4:3 buffer after capture. 3:4 is the
        // portrait orientation of the same 4:3 sensor stream.
        val strategy = when (aspect) {
            FrameAspect.R16_9 -> AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
            else -> AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(strategy)
            .build()
    }

    private fun cameraSelector(front: Boolean, lensId: String?): CameraSelector {
        if (front) return CameraSelector.DEFAULT_FRONT_CAMERA
        if (lensId == null) return CameraSelector.DEFAULT_BACK_CAMERA
        return CameraSelector.Builder()
            .addCameraFilter { cameraInfos ->
                cameraInfos.filter { info ->
                    runCatching {
                        Camera2CameraInfo.from(info).cameraId == lensId
                    }.getOrDefault(false)
                }
            }
            .build()
    }

    /**
     * Asks the HAL for its best still-image processing rather than the fast path.
     * This is the native equivalent of a GCam tuning file: high-quality noise
     * reduction and chromatic-aberration correction, with edge processing left
     * fast because Camera R adds its own luminance sharpening afterwards.
     */
    private fun applyCaptureTuning(
        builder: ImageCapture.Builder,
        tuning: CaptureTuning
    ) {
        try {
            val extender = Camera2Interop.Extender(builder)
            tuning.noiseReduction?.let {
                extender.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, it)
            }
            tuning.aberration?.let {
                extender.setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                    it
                )
            }
            tuning.edge?.let {
                extender.setCaptureRequestOption(CaptureRequest.EDGE_MODE, it)
            }
        } catch (e: Exception) {
            Log.w("CameraR", "capture tuning unavailable", e)
        }
    }

    private data class CaptureTuning(
        val noiseReduction: Int?,
        val aberration: Int?,
        val edge: Int?
    )

    private fun captureTuning(front: Boolean, lensId: String?): CaptureTuning {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return CaptureTuning(null, null, null)
        val wantedFacing = if (front) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val selected = runCatching {
            if (lensId != null) {
                manager.getCameraCharacteristics(lensId)
            } else {
                manager.cameraIdList.firstNotNullOfOrNull { id ->
                    runCatching {
                        manager.getCameraCharacteristics(id)
                            .takeIf { it.get(CameraCharacteristics.LENS_FACING) == wantedFacing }
                    }.getOrNull()
                }
            }
        }.getOrNull() ?: return CaptureTuning(null, null, null)

        val noiseModes = selected
            .get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        val noise = when {
            noiseModes?.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true ->
                CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
            noiseModes?.contains(CaptureRequest.NOISE_REDUCTION_MODE_FAST) == true ->
                CaptureRequest.NOISE_REDUCTION_MODE_FAST
            else -> null
        }

        val aberrationModes = selected
            .get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)
        val aberration = when {
            aberrationModes?.contains(
                CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
            ) == true -> CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
            aberrationModes?.contains(
                CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST
            ) == true -> CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST
            else -> null
        }

        val edgeModes = selected.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
        val edge = when {
            edgeModes?.contains(CaptureRequest.EDGE_MODE_FAST) == true ->
                CaptureRequest.EDGE_MODE_FAST
            edgeModes?.contains(CaptureRequest.EDGE_MODE_OFF) == true ->
                CaptureRequest.EDGE_MODE_OFF
            else -> null
        }

        Log.d(
            "CameraR",
            "capture tuning nr=$noise aberration=$aberration edge=$edge lens=${lensId ?: "default"}"
        )
        return CaptureTuning(noise, aberration, edge)
    }

    suspend fun takePhoto(): File {
        val capture = imageCapture ?: throw IllegalStateException("Photo mode is not ready")
        val file = File(context.cacheDir, "raw_${System.currentTimeMillis()}.jpg")
        return suspendCancellableCoroutine { continuation ->
            val options = ImageCapture.OutputFileOptions.Builder(file).build()
            capture.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (continuation.isActive) continuation.resume(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    if (continuation.isActive) continuation.resumeWithException(exception)
                }
            })
        }
    }

    suspend fun takeBurst(count: Int, onProgress: (Int) -> Unit = {}): List<File> {
        val files = ArrayList<File>(count)
        for (index in 0 until count) {
            files += takePhoto()
            onProgress(index + 1)
            if (index < count - 1) delay(140)
        }
        return files
    }

    fun setFlash(mode: FlashMode) {
        imageCapture?.flashMode = mode.toCameraX()
    }

    fun setZoom(ratio: Float) {
        val camera = camera ?: return
        val state = camera.cameraInfo.zoomState.value ?: return
        val clamped = ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        camera.cameraControl.setZoomRatio(clamped)
    }

    fun setExposure(index: Int) {
        val camera = camera ?: return
        val range = camera.cameraInfo.exposureState.exposureCompensationRange
        camera.cameraControl.setExposureCompensationIndex(index.coerceIn(range.lower, range.upper))
    }

    fun focus(x: Float, y: Float) {
        val preview = previewView ?: return
        val camera = camera ?: return
        val point = preview.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(6, TimeUnit.SECONDS).build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    fun startRecording(
        file: File,
        withAudio: Boolean,
        onEvent: (VideoRecordEvent) -> Unit
    ): Boolean {
        val capture = videoCapture ?: return false
        if (recording != null) return false
        val options = FileOutputOptions.Builder(file).build()
        var pending = capture.output.prepareRecording(context, options)
        val audioGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (withAudio && audioGranted) {
            pending = pending.withAudioEnabled()
        }
        recording = runCatching { pending.start(executor, onEvent) }.getOrNull() ?: return false
        return true
    }

    fun pauseRecording() {
        recording?.pause()
    }

    fun resumeRecording() {
        recording?.resume()
    }

    fun stopRecording() {
        recording?.stop()
        recording = null
    }

    fun unbind() {
        runCatching { provider?.unbindAll() }
        camera = null
        imageCapture = null
        videoCapture = null
        recording = null
    }

    private fun FlashMode.toCameraX(): Int = when (this) {
        FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashMode.ON -> ImageCapture.FLASH_MODE_ON
    }
}
