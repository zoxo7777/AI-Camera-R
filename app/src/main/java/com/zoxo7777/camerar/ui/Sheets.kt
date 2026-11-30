package com.zoxo7777.camerar.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zoxo7777.camerar.AppSettings
import com.zoxo7777.camerar.FrameAspect
import com.zoxo7777.camerar.camera.Capabilities
import com.zoxo7777.camerar.camera.DeviceCapabilities
import com.zoxo7777.camerar.media.MediaSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

private data class VideoChoice(
    val label: String,
    val quality: String,
    val fps: Int,
    val key: String
)

private val videoChoices = listOf(
    VideoChoice("1080p 30", "FHD", 30, Capabilities.KEY_FHD_30),
    VideoChoice("1080p 60", "FHD", 60, Capabilities.KEY_FHD_60),
    VideoChoice("4K 30", "UHD", 30, Capabilities.KEY_UHD_30),
    VideoChoice("4K 60", "UHD", 60, Capabilities.KEY_UHD_60)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: AppSettings,
    capabilities: DeviceCapabilities,
    onChange: (AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF141416),
        contentColor = Color.White,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 5.dp)
                    .clip(CircleShape)
                    .background(Color(0x55FFFFFF))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Camera R",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Computational photography, on device",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 12.sp
            )

            SectionHeader("PHOTO")
            OptionRow(
                options = listOf("Off", "Standard", "Strong"),
                selectedIndex = settings.enhance.coerceIn(0, 2),
                onSelect = { onChange(settings.copy(enhance = it)) }
            )
            Text(
                text = "Three aligned frames are merged for every photo. White balance is measured from neutral pixels, then luma and chroma are denoised before the tone curve.",
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 8.dp)
            )

            SectionHeader("ASPECT RATIO")
            OptionRow(
                options = FrameAspect.entries.map { it.label },
                selectedIndex = FrameAspect.entries.indexOfFirst { it.name == settings.aspect }
                    .coerceAtLeast(0),
                onSelect = { index ->
                    onChange(settings.copy(aspect = FrameAspect.entries[index].name))
                }
            )
            Text(
                text = "1:1 and 21:9 crop the full 4:3 capture. Video always records 16:9.",
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 8.dp)
            )

            SectionHeader("VIDEO")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                videoChoices.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { choice ->
                            val supported = capabilities.video[choice.key] == true
                            val selected = settings.videoQuality == choice.quality && settings.videoFps == choice.fps
                            VideoChip(
                                label = choice.label,
                                supported = supported,
                                selected = selected,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (supported) {
                                        onChange(
                                            settings.copy(
                                                videoQuality = choice.quality,
                                                videoFps = choice.fps
                                            )
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
            if (capabilities.video[Capabilities.KEY_UHD_60] != true) {
                Text(
                    text = "This device does not expose 4K 60. Camera R will record 4K 30 instead — no fake frames.",
                    color = Color(0xFFFFD60A).copy(alpha = 0.75f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            SwitchRow("Video stabilization", settings.stabilization) {
                onChange(settings.copy(stabilization = it))
            }
            SwitchRow("Record audio", settings.audio) {
                onChange(settings.copy(audio = it))
            }

            SectionHeader("CAMERA")
            SwitchRow("Grid", settings.grid) { onChange(settings.copy(grid = it)) }
            SwitchRow("Shutter sound", settings.shutterSound) {
                onChange(settings.copy(shutterSound = it))
            }

            SectionHeader("THIS PHONE")
            InfoRow("Sensor capture", "${capabilities.maxPhotoMp} MP max JPEG")
            InfoRow("64MP mode", if (capabilities.has64Mp) "Available" else "Not exposed")
            InfoRow(
                "Lenses",
                capabilities.backLenses.joinToString(", ") {
                    if (it.isMain) "Wide" else it.label
                }.ifBlank { "Main" }
            )
            InfoRow(
                "Video",
                videoChoices.filter { capabilities.video[it.key] == true }
                    .joinToString(", ") { it.label }
                    .ifBlank { "1080p 30" }
            )
            InfoRow("Processing", "100% on-device")

            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Camera R 2.0.0",
                color = Color.White.copy(alpha = 0.3f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = Color.White.copy(alpha = 0.45f),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.3.sp,
        modifier = Modifier.padding(top = 26.dp, bottom = 10.dp)
    )
}

@Composable
private fun OptionRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) Color.White else Color(0xFF27272A))
                    .clickable { onSelect(index) }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) Color.Black else Color.White,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun VideoChip(
    label: String,
    supported: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    selected -> Color.White
                    supported -> Color(0xFF27272A)
                    else -> Color(0xFF1C1C1E)
                }
            )
            .clickable(enabled = supported, onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = when {
                selected -> Color.Black
                supported -> Color.White
                else -> Color.White.copy(alpha = 0.25f)
            },
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
        if (!supported) {
            Text(
                text = "Not supported",
                color = Color.White.copy(alpha = 0.25f),
                fontSize = 9.sp
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 14.sp,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF34C759),
                uncheckedThumbColor = Color(0xFF8E8E93),
                uncheckedTrackColor = Color(0xFF2C2C2E),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun ViewerDialog(
    uri: Uri,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isVideo = remember(uri) {
        context.contentResolver.getType(uri)?.startsWith("video") == true
    }
    val bitmap by produceState<Bitmap?>(initialValue = null, uri, isVideo) {
        value = withContext(Dispatchers.IO) {
            if (isVideo) {
                MediaSaver.openVideoFrame(context, uri)
            } else {
                MediaSaver.openBitmap(context.contentResolver, uri)
            }
        }
    }
    var zoom by remember(uri) { mutableFloatStateOf(1f) }
    var pan by remember(uri) { mutableStateOf(Offset.Zero) }
    var viewport by remember(uri) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(uri) {
        zoom = 1f
        pan = Offset.Zero
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val next = (zoom * zoomChange).coerceIn(1f, 6f)
        zoom = next
        val current = bitmap
        if (next <= 1.01f) {
            pan = Offset.Zero
        } else if (current != null) {
            pan = clampPan(pan + panChange, maxPan(viewport, current, next))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            val image = bitmap
            if (image != null) {
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "Captured photo",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 70.dp)
                        .onSizeChanged { viewport = it }
                        .pointerInput(uri) {
                            detectTapGestures(onDoubleTap = { tap ->
                                if (zoom > 1.05f) {
                                    zoom = 1f
                                    pan = Offset.Zero
                                } else {
                                    val target = 2.5f
                                    val center = Offset(size.width / 2f, size.height / 2f)
                                    val wanted = (center - tap) * (target - 1f)
                                    zoom = target
                                    pan = clampPan(wanted, maxPan(viewport, image, target))
                                }
                            })
                        }
                        .transformable(transformState)
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = pan.x
                            translationY = pan.y
                        },
                    contentScale = ContentScale.Fit
                )
            } else {
                Text(
                    text = "Loading…",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            if (isVideo) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(66.dp)
                        .clip(CircleShape)
                        .background(Color(0x99000000))
                        .clickable {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "video/mp4")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(intent)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play video",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color(0x66000000))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 34.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionButton(Icons.Rounded.Share, "Share") {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = context.contentResolver.getType(uri) ?: "image/*"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share"))
                }
                ActionButton(Icons.Rounded.Delete, "Delete") {
                    MediaSaver.delete(context, uri)
                    onDelete()
                }
            }
        }
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0x66000000))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = label, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
    }
}

private fun maxPan(viewport: IntSize, image: Bitmap, zoom: Float): Offset {
    if (viewport.width <= 0 || viewport.height <= 0) return Offset.Zero
    val imageAspect = image.width.toFloat() / image.height.coerceAtLeast(1)
    val viewAspect = viewport.width.toFloat() / viewport.height.coerceAtLeast(1)
    val shownWidth: Float
    val shownHeight: Float
    if (imageAspect > viewAspect) {
        shownWidth = viewport.width.toFloat()
        shownHeight = shownWidth / imageAspect
    } else {
        shownHeight = viewport.height.toFloat()
        shownWidth = shownHeight * imageAspect
    }
    return Offset(
        max(0f, (shownWidth * zoom - viewport.width) / 2f),
        max(0f, (shownHeight * zoom - viewport.height) / 2f)
    )
}

private fun clampPan(value: Offset, bounds: Offset): Offset = Offset(
    value.x.coerceIn(-bounds.x, bounds.x),
    value.y.coerceIn(-bounds.y, bounds.y)
)
