package com.zoxo7777.camerar.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodecList
import android.media.MediaFormat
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
        val sizes = map.getOutputSizes(SurfaceTexture::class.java) ?: return false
        val size = sizes.firstOrNull { it.width == width && it.height == height } ?: return false
        val minDuration = map.getOutputMinFrameDuration(SurfaceTexture::class.java, size)
        val streamOk = minDuration > 0 && minDuration <= (1_000_000_000L / fps) + 1_500_000L
        return streamOk && encoderSupports(width, height, fps)
    }

    private fun encoderSupports(width: Int, height: Int, fps: Int): Boolean {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (info in infos) {
            if (!info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(MIME, ignoreCase = true) }) continue
            val caps = runCatching { info.getCapabilitiesForType(MIME) }.getOrNull() ?: continue
            val video = caps.videoCapabilities ?: continue
            val sizeOk = runCatching { video.isSizeSupported(width, height) }.getOrDefault(false)
            if (sizeOk && video.supportedFrameRates.upper >= fps) return true
        }
        return false
    }
}
