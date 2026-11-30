package com.zoxo7777.camerar.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import android.util.SizeF
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/** One back lens the phone actually exposes to third-party camera apps. */
data class LensInfo(
    val id: String,
    val label: String,
    val isMain: Boolean,
    val isUltraWide: Boolean,
    val isMacro: Boolean,
    val isTele: Boolean,
    val megapixels: Int,
    val equivalentMm: Int
)

data class DeviceCapabilities(
    val maxPhotoMp: Int,
    val maxJpegSize: Size?,
    val has64Mp: Boolean,
    val hasFlash: Boolean,
    val hasFront: Boolean,
    val video: Map<String, Boolean>,
    val backLenses: List<LensInfo> = emptyList()
)

object Capabilities {

    const val KEY_FHD_30 = "FHD30"
    const val KEY_FHD_60 = "FHD60"
    const val KEY_UHD_30 = "UHD30"
    const val KEY_UHD_60 = "UHD60"

    private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC

    fun load(context: Context): DeviceCapabilities {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val backCameras = ArrayList<BackCamera>()
        var front = false

        for (id in manager.cameraIdList) {
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            when (chars.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> {
                    val jpeg = largestJpeg(chars) ?: continue
                    val mp = ((jpeg.width.toLong() * jpeg.height) / 1_000_000L).toInt()
                    // Depth and other assist cameras rarely expose a real JPEG stream.
                    if (mp < 1) continue
                    val focal = chars
                        .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                        ?.firstOrNull() ?: 0f
                    val physical = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    val sensorWidth = physical?.width ?: 0f
                    val sensorHeight = physical?.height ?: 0f
                    val diagonal = hypot(sensorWidth, sensorHeight)
                    val equivalent = if (focal > 0f && diagonal > 0f) {
                        (focal * 43.266f / diagonal).roundToInt()
                    } else {
                        0
                    }
                    val fixedFocus = (chars
                        .get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) <= 0.01f
                    backCameras += BackCamera(
                        id = id,
                        chars = chars,
                        jpeg = jpeg,
                        megapixels = mp,
                        focalLength = focal,
                        sensorWidth = sensorWidth,
                        sensorHeight = sensorHeight,
                        equivalentMm = equivalent,
                        fixedFocus = fixedFocus
                    )
                }

                CameraCharacteristics.LENS_FACING_FRONT -> front = true
            }
        }

        val main = backCameras.maxWithOrNull(
            compareBy<BackCamera> { it.sensorWidth * it.sensorHeight }
                .thenBy { it.megapixels }
        )
        val maxJpeg = main?.jpeg ?: Size(4000, 3000)
        val mp = main?.megapixels ?: 12
        val lenses = buildLenses(backCameras, main)

        val video = if (main != null) {
            mapOf(
                KEY_FHD_30 to supportsVideo(main.chars, 1920, 1080, 30),
                KEY_FHD_60 to supportsVideo(main.chars, 1920, 1080, 60),
                KEY_UHD_30 to supportsVideo(main.chars, 3840, 2160, 30),
                KEY_UHD_60 to supportsVideo(main.chars, 3840, 2160, 60)
            )
        } else {
            emptyMap()
        }

        return DeviceCapabilities(
            maxPhotoMp = mp,
            maxJpegSize = maxJpeg,
            has64Mp = mp >= 40,
            hasFlash = main?.chars?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            hasFront = front,
            video = video,
            backLenses = lenses
        )
    }

    fun maxJpegSize(context: Context): Size? =
        runCatching { load(context).maxJpegSize }.getOrNull()

    private fun largestJpeg(chars: CameraCharacteristics): Size? {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val standard = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val high = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                ?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        } else {
            emptyList()
        }
        return (standard + high).maxByOrNull { it.width.toLong() * it.height }
    }

    /**
     * Names the lenses the way a camera app would. The main sensor is the biggest
     * one; a noticeably wider field of view is the ultra-wide; a small fixed-focus
     * sensor beside the main one is the macro.
     */
    private fun buildLenses(cameras: List<BackCamera>, main: BackCamera?): List<LensInfo> {
        if (main == null) return emptyList()
        val mainEquivalent = if (main.equivalentMm > 0) main.equivalentMm else 26
        val lenses = ArrayList<LensInfo>()
        lenses += LensInfo(
            id = main.id,
            label = "1×",
            isMain = true,
            isUltraWide = false,
            isMacro = false,
            isTele = false,
            megapixels = main.megapixels,
            equivalentMm = mainEquivalent
        )

        for (camera in cameras) {
            if (camera.id == main.id) continue
            val ratio = if (camera.equivalentMm > 0) {
                camera.equivalentMm.toFloat() / mainEquivalent
            } else {
                1f
            }
            val lens = when {
                ratio <= 0.82f -> LensInfo(
                    id = camera.id,
                    label = zoomLabel(ratio),
                    isMain = false,
                    isUltraWide = true,
                    isMacro = false,
                    isTele = false,
                    megapixels = camera.megapixels,
                    equivalentMm = camera.equivalentMm
                )

                camera.fixedFocus && camera.megapixels <= 5 -> LensInfo(
                    id = camera.id,
                    label = "Macro",
                    isMain = false,
                    isUltraWide = false,
                    isMacro = true,
                    isTele = false,
                    megapixels = camera.megapixels,
                    equivalentMm = camera.equivalentMm
                )

                ratio >= 1.6f -> LensInfo(
                    id = camera.id,
                    label = zoomLabel(ratio),
                    isMain = false,
                    isUltraWide = false,
                    isMacro = false,
                    isTele = true,
                    megapixels = camera.megapixels,
                    equivalentMm = camera.equivalentMm
                )

                else -> null
            } ?: continue
            lenses += lens
        }

        return lenses.sortedWith(
            compareBy<LensInfo> {
                when {
                    it.isUltraWide -> 0
                    it.isMain -> 1
                    it.isTele -> 2
                    else -> 3
                }
            }.thenByDescending { it.megapixels }
        )
    }

    private fun zoomLabel(ratio: Float): String {
        val rounded = (ratio * 10f).roundToInt() / 10f
        return if (rounded == rounded.toInt().toFloat()) {
            "${rounded.toInt()}×"
        } else {
            String.format(Locale.US, "%.1f×", rounded)
        }
    }

    private fun supportsVideo(
        chars: CameraCharacteristics?,
        width: Int,
        height: Int,
        fps: Int
    ): Boolean {
        if (chars == null) return false
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
        val stream = findStream(map, width, height) ?: return false
        if (!encoderSupports(width, height, fps)) return false
        val minDuration = runCatching {
            map.getOutputMinFrameDuration(stream.first, stream.second)
        }.getOrDefault(0L)
        val streamOk = minDuration > 0 && minDuration <= (1_000_000_000L / fps) + 1_500_000L
        if (streamOk) return true
        // 1080p60 is routinely under-reported. MIUI's Note 10S HAL advertises a 30 fps
        // min frame duration for a stream its own camera app records at 60. Trust the
        // encoder there and let the bind fall back, with a notice, if the camera refuses.
        return fps >= 60 && width <= 1920 && height <= 1080
    }

    /** Some HALs only list video sizes for MediaRecorder/MediaCodec, not SurfaceTexture. */
    private fun findStream(
        map: StreamConfigurationMap,
        width: Int,
        height: Int
    ): Pair<Class<*>, Size>? {
        val classes = listOf(
            SurfaceTexture::class.java,
            MediaRecorder::class.java,
            MediaCodec::class.java
        )
        for (cls in classes) {
            val size = runCatching { map.getOutputSizes(cls) }.getOrNull()
                ?.firstOrNull { it.width == width && it.height == height } ?: continue
            return cls to size
        }
        return null
    }

    private fun encoderSupports(width: Int, height: Int, fps: Int): Boolean {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (info in infos) {
            if (!info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(MIME, ignoreCase = true) }) continue
            val caps = runCatching { info.getCapabilitiesForType(MIME) }.getOrNull() ?: continue
            val video = caps.videoCapabilities ?: continue
            val sizeOk = runCatching { video.isSizeSupported(width, height) }.getOrDefault(false)
            if (!sizeOk) continue
            if (runCatching { video.areSizeAndRateSupported(width, height, fps.toDouble()) }
                    .getOrDefault(false)
            ) {
                return true
            }
            val forSize = runCatching { video.getSupportedFrameRatesFor(width, height) }.getOrNull()
            if (forSize != null && forSize.upper >= fps) return true
            // Per-size reporting is pessimistic on some encoders; the global range is
            // good enough for 1080p, but never used to claim 4K60.
            if (width <= 1920 && height <= 1080 && video.supportedFrameRates.upper >= fps) return true
        }
        return false
    }

    private data class BackCamera(
        val id: String,
        val chars: CameraCharacteristics,
        val jpeg: Size,
        val megapixels: Int,
        val focalLength: Float,
        val sensorWidth: Float,
        val sensorHeight: Float,
        val equivalentMm: Int,
        val fixedFocus: Boolean
    )
}
