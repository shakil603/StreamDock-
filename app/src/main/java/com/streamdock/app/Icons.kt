package com.streamdock.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp

/*
 * UI icons are hand-drawn with Compose Canvas so the app needs no icon
 * library and the shapes stay crisp at any density. Brand marks use the
 * real platform glyphs (Simple Icons paths in res/drawable/logo_*.xml).
 */

@Composable
fun SearchIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.11f
        drawCircle(
            color = color,
            radius = size.minDimension * 0.30f,
            center = Offset(w * 0.42f, h * 0.42f),
            style = Stroke(width = stroke)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.64f, h * 0.64f),
            end = Offset(w * 0.86f, h * 0.86f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun HomeIcon(color: Color, modifier: Modifier = Modifier, doorColor: Color = Color.White) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.08f)
            lineTo(w * 0.10f, h * 0.44f)
            lineTo(w * 0.21f, h * 0.44f)
            lineTo(w * 0.21f, h * 0.90f)
            lineTo(w * 0.79f, h * 0.90f)
            lineTo(w * 0.79f, h * 0.44f)
            lineTo(w * 0.90f, h * 0.44f)
            close()
        }
        drawPath(path, color)
        // Door cut-out (drawn in the background colour).
        drawRect(
            color = doorColor,
            topLeft = Offset(w * 0.42f, h * 0.64f),
            size = Size(w * 0.16f, h * 0.26f)
        )
    }
}

@Composable
fun TrendingIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.10f
        val pts = listOf(
            Offset(w * 0.08f, h * 0.80f),
            Offset(w * 0.38f, h * 0.53f),
            Offset(w * 0.56f, h * 0.67f),
            Offset(w * 0.86f, h * 0.28f)
        )
        for (i in 0 until pts.lastIndex) {
            drawLine(color, pts[i], pts[i + 1], strokeWidth = stroke, cap = StrokeCap.Round)
        }
        // Arrow head
        drawLine(
            color, Offset(w * 0.62f, h * 0.26f), Offset(w * 0.88f, h * 0.25f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        drawLine(
            color, Offset(w * 0.89f, h * 0.25f), Offset(w * 0.88f, h * 0.51f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
    }
}

@Composable
fun DownloadIcon(color: Color, modifier: Modifier = Modifier, bold: Boolean = false) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * if (bold) 0.15f else 0.11f
        // Shaft
        drawLine(
            color, Offset(w * 0.50f, h * 0.08f), Offset(w * 0.50f, h * 0.58f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        // Chevron
        drawLine(
            color, Offset(w * 0.26f, h * 0.40f), Offset(w * 0.50f, h * 0.64f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        drawLine(
            color, Offset(w * 0.50f, h * 0.64f), Offset(w * 0.74f, h * 0.40f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        // Tray
        drawLine(
            color, Offset(w * 0.18f, h * 0.68f), Offset(w * 0.18f, h * 0.88f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        drawLine(
            color, Offset(w * 0.18f, h * 0.88f), Offset(w * 0.82f, h * 0.88f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        drawLine(
            color, Offset(w * 0.82f, h * 0.88f), Offset(w * 0.82f, h * 0.68f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
    }
}

@Composable
fun FolderIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.08f, h * 0.24f)
            lineTo(w * 0.40f, h * 0.24f)
            lineTo(w * 0.50f, h * 0.37f)
            lineTo(w * 0.92f, h * 0.37f)
            lineTo(w * 0.92f, h * 0.84f)
            lineTo(w * 0.08f, h * 0.84f)
            close()
        }
        drawPath(path, color)
        drawLine(
            Color.White.copy(alpha = 0.55f),
            Offset(w * 0.16f, h * 0.50f), Offset(w * 0.84f, h * 0.50f),
            strokeWidth = size.minDimension * 0.05f, cap = StrokeCap.Round
        )
    }
}

@Composable
fun PersonIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawCircle(color, radius = size.minDimension * 0.17f, center = Offset(w * 0.5f, h * 0.31f))
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(w * 0.16f, h * 0.50f),
            size = Size(w * 0.68f, h * 0.52f)
        )
    }
}

@Composable
fun TrashIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.09f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.20f, h * 0.28f),
            size = Size(w * 0.60f, h * 0.60f),
            cornerRadius = CornerRadius(w * 0.08f, h * 0.08f),
            style = Stroke(width = stroke)
        )
        drawLine(color, Offset(w * 0.13f, h * 0.28f), Offset(w * 0.87f, h * 0.28f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.42f, h * 0.17f), Offset(w * 0.58f, h * 0.17f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.42f, h * 0.17f), Offset(w * 0.42f, h * 0.28f), strokeWidth = stroke)
        drawLine(color, Offset(w * 0.58f, h * 0.17f), Offset(w * 0.58f, h * 0.28f), strokeWidth = stroke)
        listOf(0.38f, 0.50f, 0.62f).forEach { x ->
            drawLine(
                color, Offset(w * x, h * 0.42f), Offset(w * x, h * 0.74f),
                strokeWidth = stroke * 0.8f, cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun CloseIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.12f
        drawLine(color, Offset(w * 0.18f, h * 0.18f), Offset(w * 0.82f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.82f, h * 0.18f), Offset(w * 0.18f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun ChevronRightIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.13f
        drawLine(color, Offset(w * 0.35f, h * 0.18f), Offset(w * 0.68f, h * 0.50f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.68f, h * 0.50f), Offset(w * 0.35f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun PlayIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.30f, h * 0.18f)
            lineTo(w * 0.30f, h * 0.82f)
            lineTo(w * 0.84f, h * 0.50f)
            close()
        }
        drawPath(path, color)
    }
}

@Composable
fun CheckIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.13f
        drawLine(color, Offset(w * 0.14f, h * 0.54f), Offset(w * 0.40f, h * 0.80f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, h * 0.80f), Offset(w * 0.88f, h * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun YouTubeMark(modifier: Modifier = Modifier, background: Color = SDColors.BrandRed, foreground: Color = Color.White) {
    Image(
        painter = painterResource(R.drawable.logo_youtube),
        contentDescription = "YouTube",
        colorFilter = ColorFilter.tint(background),
        modifier = modifier
    )
}

@Composable
fun FacebookMark(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(SDColors.FbBlue, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.logo_facebook),
            contentDescription = "Facebook",
            colorFilter = ColorFilter.tint(Color.White),
            modifier = Modifier.fillMaxSize(0.62f)
        )
    }
}

@Composable
fun InstagramMark(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFFFEDA75),
                    Color(0xFFFA7E1E),
                    Color(0xFFD62976),
                    Color(0xFF962FBF),
                    Color(0xFF4F5BD5)
                )
            ),
            shape = RoundedCornerShape(28)
        ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.logo_instagram),
            contentDescription = "Instagram",
            colorFilter = ColorFilter.tint(Color.White),
            modifier = Modifier.fillMaxSize(0.66f)
        )
    }
}

@Composable
fun TikTokMark(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Image(
            painter = painterResource(R.drawable.logo_tiktok),
            contentDescription = null,
            colorFilter = ColorFilter.tint(SDColors.TikTokCyan),
            modifier = Modifier.fillMaxSize().offset(x = (-1).dp)
        )
        Image(
            painter = painterResource(R.drawable.logo_tiktok),
            contentDescription = null,
            colorFilter = ColorFilter.tint(SDColors.TikTokPink),
            modifier = Modifier.fillMaxSize().offset(x = 1.dp, y = 0.5.dp)
        )
        Image(
            painter = painterResource(R.drawable.logo_tiktok),
            contentDescription = "TikTok",
            colorFilter = ColorFilter.tint(Color.Black),
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun TwitterMark(modifier: Modifier = Modifier, tint: Color = Color.Black) {
    Image(
        painter = painterResource(R.drawable.logo_x),
        contentDescription = "X (Twitter)",
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier
    )
}

@Composable
fun BilibiliMark(modifier: Modifier = Modifier, tint: Color = SDColors.BilibiliPink) {
    Image(
        painter = painterResource(R.drawable.logo_bilibili),
        contentDescription = "Bilibili",
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier
    )
}

@Composable
fun PlatformMark(platform: Platform, selected: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        when (platform) {
            Platform.ALL -> DownloadIcon(
                if (selected) Color.White else SDColors.BrandRed,
                Modifier.fillMaxSize(),
                bold = true
            )

            Platform.YOUTUBE -> YouTubeMark(
                modifier = Modifier.fillMaxSize(),
                background = if (selected) Color.White else SDColors.BrandRed,
                foreground = if (selected) SDColors.BrandRed else Color.White
            )

            Platform.FACEBOOK -> FacebookMark(modifier = Modifier.fillMaxSize())
            Platform.INSTAGRAM -> InstagramMark(modifier = Modifier.fillMaxSize())
            Platform.TIKTOK -> TikTokMark(modifier = Modifier.fillMaxSize())
            Platform.TWITTER -> TwitterMark(
                modifier = Modifier.fillMaxSize(),
                tint = if (selected) Color.White else Color.Black
            )
            Platform.BILIBILI -> BilibiliMark(
                modifier = Modifier.fillMaxSize(),
                tint = if (selected) Color.White else SDColors.BilibiliPink
            )

            Platform.SOUNDCLOUD -> VectorPlatformMark(
                R.drawable.logo_soundcloud, "SoundCloud",
                if (selected) Color.White else Color(0xFFFF5500), Modifier.fillMaxSize()
            )

            Platform.VIMEO -> VectorPlatformMark(
                R.drawable.logo_vimeo, "Vimeo",
                if (selected) Color.White else Color(0xFF1AB7EA), Modifier.fillMaxSize()
            )

            Platform.DAILYMOTION -> VectorPlatformMark(
                R.drawable.logo_dailymotion, "Dailymotion",
                if (selected) Color.White else Color(0xFF0066DC), Modifier.fillMaxSize()
            )

            Platform.TWITCH -> VectorPlatformMark(
                R.drawable.logo_twitch, "Twitch",
                if (selected) Color.White else Color(0xFF9146FF), Modifier.fillMaxSize()
            )

            Platform.NICONICO -> VectorPlatformMark(
                R.drawable.logo_niconico, "Niconico",
                if (selected) Color.White else Color(0xFFFF0080), Modifier.fillMaxSize()
            )

            Platform.MORE -> DownloadIcon(
                if (selected) Color.White else SDColors.BrandRed,
                Modifier.fillMaxSize(),
                bold = true
            )
        }
    }
}

@Composable
private fun VectorPlatformMark(
    icon: Int,
    label: String,
    tint: Color,
    modifier: Modifier
) {
    Image(
        painter = painterResource(icon),
        contentDescription = label,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier
    )
}
