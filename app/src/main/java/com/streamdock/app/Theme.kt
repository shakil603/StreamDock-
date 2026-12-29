package com.streamdock.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Colours matched to the reference design (download.png). */
object SDColors {
    val BrandRed = Color(0xFFF81D0C)
    val BrandOrange = Color(0xFFFF6A00)
    val BrandMid = Color(0xFFF63E08)
    val Ink = Color(0xFF111111)
    val GrayText = Color(0xFF5F6368)
    val LightGray = Color(0xFF9AA0A6)
    val Divider = Color(0xFFEEEEEE)
    val NavInactive = Color(0xFF777777)
    val FbBlue = Color(0xFF1877F2)
    val TwitterBlue = Color(0xFF1D9BF0)
    val TikTokPink = Color(0xFFFE2C55)
    val TikTokCyan = Color(0xFF25F4EE)

    /** Left-to-right red -> orange gradient used by the selected chip. */
    val BrandGradient: Brush = Brush.horizontalGradient(listOf(BrandRed, BrandOrange))

    /** Diagonal gradient used by the big centre download button. */
    val BrandGradientDiagonal: Brush =
        Brush.linearGradient(listOf(BrandRed, BrandOrange))
}

@Composable
fun StreamDockTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = SDColors.BrandRed,
        onPrimary = Color.White,
        background = Color.White,
        onBackground = SDColors.Ink,
        surface = Color.White,
        onSurface = SDColors.Ink
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
