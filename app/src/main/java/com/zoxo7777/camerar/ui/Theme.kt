package com.zoxo7777.camerar.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val CameraYellow = Color(0xFFFFD60A)
val GlassWhite = Color(0x33FFFFFF)
val GlassStroke = Color(0x2EFFFFFF)

private val CameraColors = darkColorScheme(
    primary = CameraYellow,
    onPrimary = Color.Black,
    secondary = Color.White,
    onSecondary = Color.Black,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF161618),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF242426),
    onSurfaceVariant = Color(0xFFB8B8BC)
)

@Composable
fun CameraRTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CameraColors,
        content = content
    )
}
