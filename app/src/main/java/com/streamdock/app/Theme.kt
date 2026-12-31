package com.streamdock.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Player palette from the approved StreamDock light theme.
val StreamDockRed = Color(0xFFE53935)
val StreamDockLightRed = Color(0xFFFFEBEE)
val StreamDockBgWhite = Color(0xFFFFFFFF)
val StreamDockSurfaceGray = Color(0xFFF5F6F8)
val StreamDockBorderGray = Color(0xFFE0E0E0)
val StreamDockTextDark = Color(0xFF1A1A1A)
val StreamDockTextMuted = Color(0xFF757575)

/** Colours matched to the launcher icon (and the reference design). */
object SDColors {
    // Exactly the launcher icon's gradient
    // (res/drawable/ic_launcher_background.xml):
    // #F81D0C -> #F63E08 -> #FF7A00 at 135 degrees.
    val BrandRed = Color(0xFFF81D0C)
    val BrandMid = Color(0xFFF63E08)
    val BrandOrange = Color(0xFFFF7A00)
    val Ink = Color(0xFF111111)
    val GrayText = Color(0xFF5F6368)
    val LightGray = Color(0xFF9AA0A6)
    val Divider = Color(0xFFEEEEEE)
    val NavInactive = Color(0xFF777777)
    val FbBlue = Color(0xFF1877F2)
    val TwitterBlue = Color(0xFF1D9BF0)
    val TikTokPink = Color(0xFFFE2C55)
    val TikTokCyan = Color(0xFF25F4EE)
    // Official bilibili brand pink - the colour of the "little TV" mark.
    val BilibiliPink = Color(0xFFFB7299)

    /**
     * The icon's own three-stop diagonal gradient, used for the
     * selected chip, the big centre download button and logo tiles,
     * so the whole app carries the launcher icon's colours.
     */
    val BrandGradient: Brush =
        Brush.linearGradient(listOf(BrandRed, BrandMid, BrandOrange))

    /** Alias kept for call sites that mean the big diagonal button. */
    val BrandGradientDiagonal: Brush = BrandGradient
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
