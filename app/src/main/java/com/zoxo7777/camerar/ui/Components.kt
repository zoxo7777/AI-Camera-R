package com.zoxo7777.camerar.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zoxo7777.camerar.CaptureMode
import com.zoxo7777.camerar.camera.LensInfo

@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: Dp = 44.dp,
    active: Boolean = false,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (active) Color(0xE6FFFFFF) else Color(0x59000000))
            .border(0.6.dp, if (active) Color.Transparent else GlassStroke, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) Color.Black else if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(size * 0.46f)
        )
    }
}

@Composable
fun GlassCapsule(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0x59000000))
            .border(0.6.dp, GlassStroke, CircleShape)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        content()
    }
}

@Composable
fun ShutterButton(
    recording: Boolean,
    videoMode: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (pressed) 0.9f else 1f, label = "shutterScale")
    val innerColor = if (videoMode || recording) Color(0xFFFF453A) else Color.White
    val innerSize = when {
        recording -> 32.dp
        videoMode -> 58.dp
        else -> 62.dp
    }
    Box(
        modifier = Modifier
            .size(80.dp)
            .scale(scale)
            .clip(CircleShape)
            .semantics { contentDescription = if (recording) "Stop recording" else "Shutter" }
            .border(4.dp, Color.White.copy(alpha = if (enabled) 0.95f else 0.4f), CircleShape)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(if (recording) RoundedCornerShape(9.dp) else CircleShape)
                .background(innerColor)
        )
    }
}

@Composable
fun ModeSelector(
    mode: CaptureMode,
    enabled: Boolean,
    onMode: (CaptureMode) -> Unit
) {
    // Equal widths keep every label on screen, even on narrow phones and when
    // the system navigation bar takes part of the bottom safe area.
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CaptureMode.entries.forEach { item ->
            val active = item == mode
            Text(
                text = item.label,
                color = when {
                    active -> CameraYellow
                    enabled -> Color.White.copy(alpha = 0.78f)
                    else -> Color.White.copy(alpha = 0.32f)
                },
                fontSize = if (active) 13.5.sp else 12.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                letterSpacing = 0.7.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = enabled, onClick = { onMode(item) })
                    .padding(vertical = 10.dp)
            )
        }
    }
}

private data class LensOption(
    val label: String,
    val lensId: String?,
    val zoom: Float,
    val isMacro: Boolean = false
)

/**
 * Physical lenses first (ultra-wide, main, macro), then digital zoom positions.
 * `lensId == null` means the default back camera, which is the main lens.
 */
@Composable
fun LensSelector(
    lenses: List<LensInfo>,
    activeLensId: String?,
    zoom: Float,
    zoomMax: Float,
    enabled: Boolean = true,
    onSelect: (String?, Float) -> Unit
) {
    val main = lenses.firstOrNull { it.isMain }
    val options = buildList {
        lenses.filter { it.isUltraWide }.forEach { add(LensOption(it.label, it.id, 1f)) }
        if (main != null) {
            add(LensOption("1×", null, 1f))
            listOf(2f, 3f, 5f).forEach { candidate ->
                if (candidate <= zoomMax + 0.01f) add(LensOption("${candidate.toInt()}×", null, candidate))
            }
        }
        lenses.filter { it.isMacro }
            .forEach { add(LensOption("Macro", it.id, 1f, isMacro = true)) }
        lenses.filter { it.isTele }
            .forEach { add(LensOption(it.label, it.id, 1f)) }
        if (main == null) {
            add(LensOption("1×", null, 1f))
            listOf(2f, 3f, 5f).forEach { candidate ->
                if (candidate <= zoomMax + 0.01f) {
                    add(LensOption("${candidate.toInt()}×", null, candidate))
                }
            }
        }
    }
    GlassCapsule {
        options.forEach { option ->
            val active = if (option.lensId != null) {
                activeLensId == option.lensId
            } else {
                (activeLensId == null || activeLensId == main?.id) &&
                    kotlin.math.abs(zoom - option.zoom) < 0.1f
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (active) Color(0xE6FFFFFF) else Color.Transparent)
                    .clickable(enabled = enabled) {
                        onSelect(option.lensId, option.zoom)
                    }
                    .padding(horizontal = if (option.isMacro) 13.dp else 11.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = option.label,
                    color = if (active) Color.Black else Color.White,
                    fontSize = if (option.isMacro) 11.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun ZoomSelector(
    zoom: Float,
    zoomMax: Float,
    onZoom: (Float) -> Unit
) {
    val options = remember(zoomMax) {
        buildList {
            add(1f)
            listOf(2f, 3f, 5f).forEach { if (it <= zoomMax + 0.01f) add(it) }
        }
    }
    GlassCapsule {
        options.forEach { option ->
            val active = kotlin.math.abs(zoom - option) < 0.08f
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (active) Color(0xE6FFFFFF) else Color.Transparent)
                    .clickable { onZoom(option) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (option == option.toInt().toFloat()) "${option.toInt()}×" else "${option}×",
                    color = if (active) Color.Black else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun GridOverlay() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val alpha = 0.28f
        val stroke = 0.7f
        drawLine(
            color = Color.White.copy(alpha = alpha),
            start = Offset(size.width / 3f, 0f),
            end = Offset(size.width / 3f, size.height),
            strokeWidth = stroke
        )
        drawLine(
            color = Color.White.copy(alpha = alpha),
            start = Offset(size.width * 2f / 3f, 0f),
            end = Offset(size.width * 2f / 3f, size.height),
            strokeWidth = stroke
        )
        drawLine(
            color = Color.White.copy(alpha = alpha),
            start = Offset(0f, size.height / 3f),
            end = Offset(size.width, size.height / 3f),
            strokeWidth = stroke
        )
        drawLine(
            color = Color.White.copy(alpha = alpha),
            start = Offset(0f, size.height * 2f / 3f),
            end = Offset(size.width, size.height * 2f / 3f),
            strokeWidth = stroke
        )
    }
}

@Composable
fun BusyOverlay(label: String, progress: Float?) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x4D000000)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xE61A1A1C))
                .border(0.6.dp, GlassStroke, RoundedCornerShape(20.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (progress != null) {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .width(150.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .background(CameraYellow)
                    )
                }
            }
        }
    }
}

@Composable
fun CountdownOverlay(value: Int) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = value.toString(),
            color = Color.White,
            fontSize = 96.sp,
            fontWeight = FontWeight.Light
        )
    }
}

@Composable
fun ToastCapsule(text: String) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color(0xE61A1A1C))
            .border(0.6.dp, GlassStroke, CircleShape)
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Text(text = text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun ThumbnailButton(bitmap: Bitmap?, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x33FFFFFF))
            .border(0.8.dp, Color(0x66FFFFFF), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Last capture",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
        } else {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .border(1.4.dp, Color(0x66FFFFFF), CircleShape)
            )
        }
    }
}

@Composable
fun ExposureSlider(
    modifier: Modifier = Modifier,
    fraction: Float,
    onChange: (Float) -> Unit
) {
    Box(
        modifier = modifier
            .width(30.dp)
            .height(138.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(Color(0x73000000))
            .border(0.6.dp, GlassStroke, RoundedCornerShape(15.dp))
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    val f = 1f - (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                    onChange(f)
                }
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = 26.dp)
                .width(2.dp)
                .height(88.dp)
                .clip(CircleShape)
                .background(Color(0x40FFFFFF))
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 34.dp)
                .width(2.dp)
                .height((88 * fraction).coerceIn(2f, 88f).dp)
                .clip(CircleShape)
                .background(CameraYellow)
        )
        Icon(
            imageVector = Icons.Rounded.WbSunny,
            contentDescription = "Exposure",
            tint = Color.White,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
                .size(15.dp)
        )
    }
}
