package com.zoxo7777.camerar.ui

import android.graphics.Bitmap
import android.media.MediaActionSound
import android.net.Uri
import android.util.Log
import androidx.camera.video.Quality
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zoxo7777.camerar.AppSettings
import com.zoxo7777.camerar.CaptureMode
import com.zoxo7777.camerar.FlashMode
import com.zoxo7777.camerar.FrameAspect
import com.zoxo7777.camerar.SettingsStore
import com.zoxo7777.camerar.camera.CameraController
import com.zoxo7777.camerar.camera.Capabilities
import com.zoxo7777.camerar.media.MediaSaver
import com.zoxo7777.camerar.photo.PhotoProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun CameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    val store = remember { SettingsStore(context) }
    val capabilities = remember {
        runCatching { Capabilities.load(context) }.getOrElse {
            com.zoxo7777.camerar.camera.DeviceCapabilities(
                maxPhotoMp = 12,
                maxJpegSize = null,
                has64Mp = false,
                hasFlash = true,
                hasFront = true,
                video = emptyMap(),
                backLenses = emptyList()
            )
        }
    }
    var settings by remember { mutableStateOf(store.load()) }
    val aspect = settings.frameAspect
    var lastShot by remember { mutableStateOf(store.lastUri) }
    var thumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var viewerOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }

    var mode by remember { mutableStateOf(CaptureMode.PHOTO) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf(FlashMode.OFF) }
    // null = the phone's default back camera (the main lens).
    var lensId by remember { mutableStateOf<String?>(null) }
    var pendingZoom by remember { mutableStateOf<Float?>(null) }
    var aspectMenu by remember { mutableStateOf(false) }

    var previewReady by remember { mutableStateOf(false) }
    var cameraReady by remember { mutableStateOf(false) }
    var rebindTick by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableStateOf(1f) }
    var zoomMin by remember { mutableStateOf(1f) }
    var zoomMax by remember { mutableStateOf(1f) }
    var exposureMin by remember { mutableIntStateOf(0) }
    var exposureMax by remember { mutableIntStateOf(0) }
    var exposureFraction by remember { mutableStateOf(0.5f) }

    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var busyProgress by remember { mutableStateOf<Float?>(null) }
    var countdown by remember { mutableStateOf<Int?>(null) }
    var shutterFlash by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusTick by remember { mutableIntStateOf(0) }

    var recording by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var recordSeconds by remember { mutableIntStateOf(0) }
    var torch by remember { mutableStateOf(false) }

    val controller = remember { CameraController(context, lifecycleOwner) }
    val shutterSound = remember { MediaActionSound() }

    DisposableEffect(Unit) {
        onDispose {
            controller.unbind()
            shutterSound.release()
        }
    }

    SideEffect {
        controller.onError = { message ->
            toast = message
            cameraReady = false
        }
    }

    val updateSettings: (AppSettings) -> Unit = { next ->
        settings = next
        store.save(next)
    }

    LaunchedEffect(capabilities) {
        Log.d(
            "CameraR",
            "lenses=" + capabilities.backLenses.joinToString { "${it.label}:${it.id}" }
                .ifBlank { "none detected" }
        )
    }

    LaunchedEffect(Unit) {
        lastShot?.let { uri ->
            thumbnail = withContext(Dispatchers.IO) { MediaSaver.loadThumbnail(context, uri) }
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2600)
            toast = null
        }
    }

    LaunchedEffect(focusTick) {
        if (focusTick > 0) {
            delay(3000)
            focusPoint = null
        }
    }

    LaunchedEffect(recording, paused) {
        while (recording && !paused) {
            delay(1000)
            recordSeconds += 1
        }
    }

    LaunchedEffect(
        previewReady, mode, front, lensId, settings.aspect, settings.videoFps,
        settings.videoQuality, settings.stabilization, rebindTick
    ) {
        if (!previewReady || recording) return@LaunchedEffect
        cameraReady = false
        val quality = if (settings.videoQuality == "UHD") Quality.UHD else Quality.FHD
        val effectiveAspect = if (mode == CaptureMode.VIDEO) FrameAspect.R16_9 else aspect
        val requestedLens = if (front) null else lensId
        val result = controller.bind(
            mode = mode,
            front = front,
            aspect = effectiveAspect,
            quality = quality,
            fps = settings.videoFps,
            stabilize = settings.stabilization,
            flash = flash,
            lensId = requestedLens
        )
        if (result != null) {
            zoomMin = result.zoomMin
            zoomMax = result.zoomMax
            exposureMin = result.exposureMin
            exposureMax = result.exposureMax
            zoom = (pendingZoom ?: 1f).coerceIn(zoomMin, zoomMax)
            pendingZoom = null
            controller.setZoom(zoom)
            controller.setFlash(flash)
            cameraReady = true
            if (mode == CaptureMode.VIDEO && result.videoFellBackTo30) {
                toast = "This camera refused 60 fps — recording at 30 fps"
            }
            Log.d(
                "CameraR",
                "bound mode=$mode fps=${settings.videoFps} " +
                    "fellBack=${result.videoFellBackTo30} lens=${requestedLens ?: "default"} " +
                    "ready for capture"
            )
        } else if (requestedLens != null) {
            // The HAL refused that physical camera. Fall back instead of leaving
            // a black preview; the user keeps the main lens and gets a notice.
            lensId = null
            pendingZoom = null
            toast = "That lens is unavailable — using 1×"
            rebindTick++
        } else {
            Log.e("CameraR", "bind returned null for mode=$mode")
        }
    }

    LaunchedEffect(flash) {
        controller.setFlash(flash)
    }

    val transformState = rememberTransformableState { zoomChange, _, _ ->
        val next = (zoom * zoomChange).coerceIn(zoomMin, zoomMax)
        zoom = next
        controller.setZoom(next)
    }

    fun playShutterFeedback() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (settings.shutterSound) {
            runCatching { shutterSound.play(MediaActionSound.SHUTTER_CLICK) }
        }
    }

    fun enhanceStrength(): Float = when (settings.enhance) {
        0 -> 0f
        1 -> 0.62f
        else -> 0.95f
    }

    val savePhoto: suspend (File, String, PhotoProcessor.Result) -> Unit = { file, name, result ->
        val uri = withContext(Dispatchers.IO) { MediaSaver.saveImage(context, file, name) }
        Log.d("CameraR", "savePhoto $name -> $uri (${result.width}x${result.height})")
        if (uri != null) {
            lastShot = uri
            store.lastUri = uri
            thumbnail = withContext(Dispatchers.IO) { MediaSaver.loadThumbnail(context, uri) }
            toast = if (result.width > 0) {
                "Saved ${result.width} × ${result.height}"
            } else {
                "Saved to DCIM/CameraR"
            }
        } else {
            toast = "Could not save photo"
        }
    }

    val onShutter: () -> Unit = {
        Log.d(
            "CameraR",
            "shutter mode=$mode ready=$cameraReady busy=$isBusy countdown=$countdown recording=$recording"
        )
        if (mode == CaptureMode.VIDEO) {
            if (!recording) {
                if (!cameraReady) {
                    toast = "Camera is warming up"
                } else {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val file = File(context.cacheDir, "vid_$stamp.mp4")
                    recordSeconds = 0
                    paused = false
                    torch = false
                    val started = controller.startRecording(file, settings.audio) { event ->
                        when (event) {
                            is VideoRecordEvent.Start -> {
                                recording = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            is VideoRecordEvent.Pause -> paused = true
                            is VideoRecordEvent.Resume -> paused = false
                            is VideoRecordEvent.Finalize -> {
                                recording = false
                                paused = false
                                controller.setTorch(false)
                                torch = false
                                if (event.error == VideoRecordEvent.Finalize.ERROR_NONE) {
                                    scope.launch {
                                        val uri = withContext(Dispatchers.IO) {
                                            MediaSaver.saveVideo(context, file, "VID_$stamp.mp4")
                                        }
                                        if (uri != null) {
                                            lastShot = uri
                                            store.lastUri = uri
                                            thumbnail = withContext(Dispatchers.IO) {
                                                MediaSaver.loadThumbnail(context, uri)
                                            }
                                            val measured = withContext(Dispatchers.IO) {
                                                MediaSaver.videoFrameRate(context, uri)
                                            }
                                            toast = when {
                                                measured == null -> "Video saved"
                                                settings.videoFps >= 60 && measured < 50 ->
                                                    "Saved at $measured fps — 60 fps wasn't available"
                                                else -> "Video saved · $measured fps"
                                            }
                                            Log.d("CameraR", "savePhoto VID_$stamp.mp4 -> $uri fps=$measured")
                                        } else {
                                            toast = "Could not save video"
                                        }
                                    }
                                } else {
                                    toast = "Recording failed (${event.error})"
                                }
                            }
                            else -> Unit
                        }
                    }
                    if (!started) toast = "Recording could not start"
                }
            } else {
                controller.stopRecording()
            }
        } else if (!isBusy && countdown == null && !cameraReady) {
            toast = "Camera is warming up"
            rebindTick++
        } else if (!isBusy && countdown == null) {
            scope.launch {
                if (settings.timerSeconds > 0) {
                    for (tick in settings.timerSeconds downTo 1) {
                        countdown = tick
                        delay(1000)
                    }
                    countdown = null
                }
                playShutterFeedback()
                isBusy = true
                busyProgress = 0f
                shutterFlash = true
                delay(70)
                shutterFlash = false
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                try {
                    when (mode) {
                        CaptureMode.NIGHT -> {
                            busyLabel = "Night mode"
                            val frames = controller.takeBurst(3) { captured ->
                                busyLabel = "Capturing $captured/3"
                            }
                            busyLabel = "Merging 3 frames"
                            val out = File(context.cacheDir, "night_$stamp.jpg")
                            val result = withContext(Dispatchers.Default) {
                                PhotoProcessor.stackNight(
                                    frames, out, enhanceStrength(),
                                    cropRatio = aspect.cropRatio
                                ) { progress -> busyProgress = progress }
                            }
                            if (result.ok) {
                                frames.forEach { it.delete() }
                                savePhoto(out, "IMG_$stamp.jpg", result)
                            } else if (frames.isNotEmpty()) {
                                // Never drop the shot: fall back to its first frame.
                                val single = File(context.cacheDir, "night_single_$stamp.jpg")
                                val saved = withContext(Dispatchers.Default) {
                                    PhotoProcessor.enhance(
                                        frames.first(), single, enhanceStrength(),
                                        cropRatio = aspect.cropRatio
                                    )
                                }
                                if (saved.ok) {
                                    frames.forEach { it.delete() }
                                    toast = "Saved single frame (merge failed)"
                                    savePhoto(single, "IMG_$stamp.jpg", saved)
                                } else {
                                    toast = "Saved single frame (processing skipped)"
                                    savePhoto(
                                        frames.first(), "IMG_$stamp.jpg",
                                        PhotoProcessor.Result(true, 0, 0)
                                    )
                                    frames.drop(1).forEach { it.delete() }
                                }
                            } else {
                                toast = "Night capture failed"
                            }
                        }

                        CaptureMode.PHOTO -> {
                            busyLabel = "Frame 1/3"
                            val frames = controller.takeBurst(3) { captured ->
                                busyLabel = "Frame $captured/3"
                            }
                            busyLabel = "Reducing noise"
                            val out = File(context.cacheDir, "shot_$stamp.jpg")
                            val result = withContext(Dispatchers.Default) {
                                PhotoProcessor.stackPhoto(
                                    frames, out, enhanceStrength(),
                                    cropRatio = aspect.cropRatio
                                ) { progress -> busyProgress = progress }
                            }
                            if (result.ok) {
                                frames.forEach { it.delete() }
                                savePhoto(out, "IMG_$stamp.jpg", result)
                            } else if (frames.isNotEmpty()) {
                                val single = File(context.cacheDir, "photo_single_$stamp.jpg")
                                val saved = withContext(Dispatchers.Default) {
                                    PhotoProcessor.enhance(
                                        frames.first(), single, enhanceStrength(),
                                        cropRatio = aspect.cropRatio
                                    )
                                }
                                if (saved.ok) {
                                    frames.forEach { it.delete() }
                                    toast = "Saved single frame (merge failed)"
                                    savePhoto(single, "IMG_$stamp.jpg", saved)
                                } else {
                                    toast = "Saved single frame (processing skipped)"
                                    savePhoto(
                                        frames.first(), "IMG_$stamp.jpg",
                                        PhotoProcessor.Result(true, 0, 0)
                                    )
                                    frames.drop(1).forEach { it.delete() }
                                }
                            } else {
                                toast = "Photo capture failed"
                            }
                        }

                        CaptureMode.PRO -> {
                            busyLabel = "64MP capture"
                            val raw = controller.takePhoto()
                            busyLabel = "Enhancing 64MP"
                            val out = File(context.cacheDir, "shot_$stamp.jpg")
                            val result = withContext(Dispatchers.Default) {
                                PhotoProcessor.enhance(
                                    raw,
                                    out,
                                    enhanceStrength(),
                                    night = false,
                                    cropRatio = aspect.cropRatio
                                ) { progress -> busyProgress = progress }
                            }
                            if (result.ok) {
                                raw.delete()
                                savePhoto(out, "IMG_$stamp.jpg", result)
                            } else {
                                // Enhancement needs a full-resolution bitmap; on a 64MP
                                // frame that can exceed the heap. Keep the original rather
                                // than deleting the only copy.
                                toast = "Saved 64MP (enhancement skipped, low memory)"
                                savePhoto(raw, "IMG_$stamp.jpg", PhotoProcessor.Result(true, 0, 0))
                            }
                        }

                        CaptureMode.VIDEO -> Unit
                    }
                } catch (e: Exception) {
                    Log.e("CameraR", "capture failed in $mode", e)
                    toast = e.message ?: "Capture failed"
                } finally {
                    isBusy = false
                    busyProgress = null
                    busyLabel = ""
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                controller.previewView = view
            }
        )

        LaunchedEffect(Unit) {
            delay(60)
            previewReady = true
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            focusPoint = offset
                            focusTick += 1
                            controller.focus(offset.x, offset.y)
                        },
                        onDoubleTap = { offset ->
                            val target = if (zoom > 1.05f) 1f else 2f.coerceAtMost(zoomMax)
                            zoom = target
                            controller.setZoom(target)
                            focusPoint = offset
                            focusTick += 1
                            controller.focus(offset.x, offset.y)
                        }
                    )
                }
                .transformable(transformState)
        )

        if (settings.grid) {
            GridOverlay()
        }

        if (shutterFlash) {
            Box(modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.92f)))
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xC2000000), Color(0x00000000))
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    icon = when (flash) {
                        FlashMode.OFF -> Icons.Rounded.FlashOff
                        FlashMode.AUTO -> Icons.Rounded.FlashAuto
                        FlashMode.ON -> Icons.Rounded.FlashOn
                    },
                    contentDescription = "Flash",
                    onClick = { flash = flash.next() },
                    active = flash != FlashMode.OFF,
                    enabled = mode != CaptureMode.VIDEO || capabilities.hasFlash
                )

                Spacer(modifier = Modifier.width(10.dp))

                GlassCapsule {
                    MiniPill(
                        icon = Icons.Rounded.Timer,
                        label = if (settings.timerSeconds == 0) null else "${settings.timerSeconds}s",
                        active = settings.timerSeconds != 0
                    ) {
                        val next = when (settings.timerSeconds) {
                            0 -> 3
                            3 -> 10
                            else -> 0
                        }
                        updateSettings(settings.copy(timerSeconds = next))
                    }
                    MiniPill(
                        icon = Icons.Rounded.GridOn,
                        label = null,
                        active = settings.grid
                    ) {
                        updateSettings(settings.copy(grid = !settings.grid))
                    }
                    if (!recording && mode != CaptureMode.VIDEO) {
                        Box(
                            modifier = Modifier.semantics {
                                contentDescription = "Aspect ratio"
                            }
                        ) {
                            MiniPill(
                                icon = Icons.Rounded.Crop,
                                label = aspect.label,
                                active = aspect != FrameAspect.R3_4
                            ) {
                                aspectMenu = true
                            }
                            DropdownMenu(
                                expanded = aspectMenu,
                                onDismissRequest = { aspectMenu = false },
                                containerColor = Color(0xFF1C1C1E)
                            ) {
                                FrameAspect.entries.forEach { item ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = item.label,
                                                color = Color.White,
                                                fontSize = 13.sp
                                            )
                                        },
                                        onClick = {
                                            updateSettings(settings.copy(aspect = item.name))
                                            aspectMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                GlassIconButton(
                    icon = Icons.Rounded.Settings,
                    contentDescription = "Settings",
                    onClick = { settingsOpen = true },
                    enabled = !recording && !isBusy
                )
            }

            val hint = when (mode) {
                CaptureMode.NIGHT -> "Hold still • 3 frames merged"
                CaptureMode.PHOTO -> "3 frames • noise reduced"
                CaptureMode.PRO -> if (capabilities.has64Mp) {
                    "64MP full resolution"
                } else {
                    "Max ${capabilities.maxPhotoMp}MP on this phone"
                }
                else -> null
            }
            if (hint != null && !recording) {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .clip(CircleShape)
                        .background(Color(0x66000000))
                        .border(0.5.dp, GlassStroke, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(text = hint, color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                }
            }

            if (recording || paused) {
                Row(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC1A1A1C))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (paused) Color(0xFFFF9F0A) else Color(0xFFFF453A))
                    )
                    Text(
                        text = formatDuration(recordSeconds),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 7.dp)
                    )
                    if (paused) {
                        Text(
                            text = "PAUSED",
                            color = Color(0xFFFF9F0A),
                            fontSize = 10.sp,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
        }

        val focus = focusPoint
        if (focus != null) {
            val maxSliderX = with(LocalDensity.current) {
                (LocalConfiguration.current.screenWidthDp.dp - 46.dp).toPx()
            }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (focus.x - 37.dp.toPx()).roundToInt(),
                            (focus.y - 37.dp.toPx()).roundToInt()
                        )
                    }
                    .size(74.dp)
                    .border(1.2.dp, CameraYellow, RoundedCornerShape(8.dp))
            )
            if (exposureMax > exposureMin) {
                Box(
                    modifier = Modifier.offset {
                        IntOffset(
                            (focus.x + 24.dp.toPx()).coerceAtMost(maxSliderX).roundToInt(),
                            (focus.y - 69.dp.toPx()).roundToInt()
                        )
                    }
                ) {
                    ExposureSlider(fraction = exposureFraction) { value ->
                        exposureFraction = value
                        controller.setExposure(
                            exposureMin + ((exposureMax - exposureMin) * value).roundToInt()
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0x00000000), Color(0xB3000000), Color(0xFF000000))
                    )
                )
                .navigationBarsPadding()
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!recording) {
                if (mode != CaptureMode.VIDEO) {
                    LensSelector(
                        lenses = if (front) emptyList() else capabilities.backLenses,
                        activeLensId = if (front) null else lensId,
                        zoom = zoom,
                        zoomMax = zoomMax,
                        enabled = !isBusy
                    ) { nextLens, targetZoom ->
                        if (nextLens == lensId) {
                            zoom = targetZoom.coerceIn(zoomMin, zoomMax)
                            controller.setZoom(zoom)
                        } else {
                            pendingZoom = targetZoom
                            lensId = nextLens
                            focusPoint = null
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            } else {
                Text(
                    text = if (settings.videoQuality == "UHD") "4K" else "1080p",
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 30.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (recording) {
                    GlassIconButton(
                        icon = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = if (paused) "Resume" else "Pause",
                        onClick = {
                            if (paused) controller.resumeRecording() else controller.pauseRecording()
                        }
                    )
                } else {
                    ThumbnailButton(bitmap = thumbnail) {
                        if (lastShot != null) viewerOpen = true
                    }
                }

                ShutterButton(
                    recording = recording,
                    videoMode = mode == CaptureMode.VIDEO,
                    enabled = if (recording) true else !isBusy && countdown == null,
                    onClick = onShutter
                )

                if (recording) {
                    GlassIconButton(
                        icon = Icons.Rounded.Bolt,
                        contentDescription = "Torch",
                        tint = if (torch) CameraYellow else Color.White,
                        onClick = {
                            torch = !torch
                            controller.setTorch(torch)
                        },
                        enabled = capabilities.hasFlash
                    )
                } else {
                    GlassIconButton(
                        icon = Icons.Rounded.Cameraswitch,
                        contentDescription = "Flip camera",
                        onClick = {
                            if (!isBusy) {
                                front = !front
                                lensId = null
                                pendingZoom = null
                                zoom = 1f
                                focusPoint = null
                            }
                        },
                        enabled = !isBusy && capabilities.hasFront
                    )
                }
            }

            if (!recording) {
                Spacer(modifier = Modifier.height(14.dp))
                ModeSelector(mode = mode, enabled = !isBusy) { next ->
                    if (!recording) {
                        mode = next
                        focusPoint = null
                    }
                }
            }

            if (mode == CaptureMode.VIDEO && !recording) {
                Text(
                    text = (if (settings.videoQuality == "UHD") "4K" else "1080p") +
                        " • ${settings.videoFps} fps",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    letterSpacing = 0.6.sp,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
        }

        if (isBusy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                BusyOverlay(label = busyLabel, progress = busyProgress)
            }
        }

        countdown?.let { value ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                CountdownOverlay(value)
            }
        }

        toast?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 168.dp)
            ) {
                ToastCapsule(message)
            }
        }
    }

    if (settingsOpen) {
        SettingsSheet(
            settings = settings,
            capabilities = capabilities,
            onChange = updateSettings,
            onDismiss = { settingsOpen = false }
        )
    }

    if (viewerOpen && lastShot != null) {
        ViewerDialog(
            uri = lastShot as Uri,
            onDelete = {
                lastShot = null
                store.lastUri = null
                thumbnail = null
                viewerOpen = false
            },
            onDismiss = { viewerOpen = false }
        )
    }
}

@Composable
private fun MiniPill(
    icon: ImageVector,
    label: String?,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) Color(0xE6FFFFFF) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) Color.Black else Color.White,
            modifier = Modifier.size(17.dp)
        )
        if (label != null) {
            Text(
                text = label,
                color = if (active) Color.Black else Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
}

private fun formatDuration(seconds: Int): String {
    val minutes = seconds / 60
    val remaining = seconds % 60
    return String.format(Locale.US, "%02d:%02d", minutes, remaining)
}
