package com.zoxo7777.camerar

import android.content.Context
import android.net.Uri

enum class CaptureMode(val label: String) {
    VIDEO("VIDEO"),
    PHOTO("PHOTO"),
    NIGHT("NIGHT"),
    PRO("64MP")
}

enum class FlashMode(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On");

    fun next(): FlashMode = when (this) {
        OFF -> AUTO
        AUTO -> ON
        ON -> OFF
    }
}

enum class FrameAspect(
    val label: String,
    /** Ratio of the stored (sensor-orientation) image, or null when no crop is needed. */
    val cropRatio: Float?
) {
    R1_1("1:1", 1f),
    R3_4("3:4", null),
    R16_9("16:9", null),
    R21_9("21:9", 21f / 9f)
}

data class AppSettings(
    val grid: Boolean = false,
    val timerSeconds: Int = 0,
    val enhance: Int = 1,
    val aspect: String = FrameAspect.R3_4.name,
    val videoQuality: String = "FHD",
    val videoFps: Int = 30,
    val stabilization: Boolean = true,
    val audio: Boolean = true,
    val shutterSound: Boolean = true
) {
    val frameAspect: FrameAspect
        get() = FrameAspect.entries.firstOrNull { it.name == aspect } ?: FrameAspect.R3_4
}

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("camera_r", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        grid = prefs.getBoolean("grid", false),
        timerSeconds = prefs.getInt("timer", 0),
        enhance = prefs.getInt("enhance", 1),
        aspect = prefs.getString("aspect", FrameAspect.R3_4.name) ?: FrameAspect.R3_4.name,
        videoQuality = prefs.getString("video_quality", "FHD") ?: "FHD",
        videoFps = prefs.getInt("video_fps", 30),
        stabilization = prefs.getBoolean("stabilization", true),
        audio = prefs.getBoolean("audio", true),
        shutterSound = prefs.getBoolean("shutter_sound", true)
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putBoolean("grid", settings.grid)
            .putInt("timer", settings.timerSeconds)
            .putInt("enhance", settings.enhance)
            .putString("aspect", settings.aspect)
            .putString("video_quality", settings.videoQuality)
            .putInt("video_fps", settings.videoFps)
            .putBoolean("stabilization", settings.stabilization)
            .putBoolean("audio", settings.audio)
            .putBoolean("shutter_sound", settings.shutterSound)
            .apply()
    }

    var lastUri: Uri?
        get() = prefs.getString("last_uri", null)?.let(Uri::parse)
        set(value) {
            prefs.edit().putString("last_uri", value?.toString()).apply()
        }
}
