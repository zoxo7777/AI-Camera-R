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

data class DeviceCapabilities(
    val maxPhotoMp: Int,
    val maxJpegSize: Size?,
    val has64Mp: Boolean,
    val hasFlash: Boolean,
    val hasFront: Boolean,
    val video: Map<String, Boolean>
)

object Capabilities {

    const val KEY_FHD_30 = "FHD30"
    const val KEY_FHD_60 = "FHD60"
    const val KEY_UHD_30 = "UHD30"
    const val KEY_UHD_60 = "UHD60"

    private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC

    fun load(context: Context): DeviceCapabilities {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        var back: CameraCharacteristics? = null
        var front = false
        for (id in manager.cameraIdList) {
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            when (chars.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> if (back == null) back = chars
                CameraCharacteristics.LENS_FACING_FRONT -> front = true
            }
        }
        val chars = back
        val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty().toList()
        val highResSizes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                ?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        } else {
            emptyList()
        }
        val maxJpeg = (jpegSizes + highResSizes).maxByOrNull { it.width.toLong() * it.height }
            ?: Size(4000, 3000)
        val mp = ((maxJpeg.width.toLong() * maxJpeg.height) / 1_000_000L).toInt()

        val video = mapOf(
            KEY_FHD_30 to supportsVideo(chars, 1920, 1080, 30),
            KEY_FHD_60 to supportsVideo(chars, 1920, 1080, 60),
            KEY_UHD_30 to supportsVideo(chars, 3840, 2160, 30),
            KEY_UHD_60 to supportsVideo(chars, 3840, 2160, 60)
        )

        return DeviceCapabilities(
            maxPhotoMp = mp,
            maxJpegSize = maxJpeg,
            has64Mp = mp >= 40,
            hasFlash = chars?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            hasFront = front,
            video = video
        )
    }

    fun maxJpegSize(context: Context): Size? =
        runCatching { load(context).maxJpegSize }.getOrNull()

    private fun supportsVideo(chars: CameraCharacteristics?, width: Int, height: Int, fps: Int): Boolean {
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
}
