package com.streamdock.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * All icons are hand-drawn with Compose Canvas so the app needs no icon
 * library and the shapes stay crisp at any density. Brand marks are simple
 * geometric recreations (play button, camera outline, music note, bird).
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
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(size.minDimension * 0.30f, size.minDimension * 0.30f)
        drawRoundRect(background, cornerRadius = radius)
        val tri = Path().apply {
            moveTo(w * 0.38f, h * 0.30f)
            lineTo(w * 0.68f, h * 0.50f)
            lineTo(w * 0.38f, h * 0.70f)
            close()
        }
        drawPath(tri, foreground)
    }
}

@Composable
fun FacebookMark(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(SDColors.FbBlue, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "f",
            color = Color.White,
            fontWeight = FontWeight.Black,
            fontSize = 15.sp,
            lineHeight = 15.sp,
            modifier = Modifier.offset(y = (-1).dp)
        )
    }
}

@Composable
fun InstagramMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = size.minDimension
        val gradient = Brush.linearGradient(
            colors = listOf(Color(0xFF833AB4), Color(0xFFFD1D1D), Color(0xFFFCB045)),
            start = Offset(0f, 0f),
            end = Offset(w, h)
        )
        drawRoundRect(
            brush = gradient,
            cornerRadius = CornerRadius(u * 0.28f, u * 0.28f)
        )
        val stroke = Stroke(width = u * 0.09f)
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(w * 0.23f, h * 0.23f),
            size = Size(w * 0.54f, h * 0.54f),
            cornerRadius = CornerRadius(u * 0.16f, u * 0.16f),
            style = stroke
        )
        drawCircle(
            color = Color.White,
            radius = u * 0.13f,
            center = Offset(w * 0.5f, h * 0.5f),
            style = stroke
        )
        drawCircle(
            color = Color.White,
            radius = u * 0.045f,
            center = Offset(w * 0.72f, h * 0.28f)
        )
    }
}

@Composable
fun TikTokMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = size.minDimension

        fun note(color: Color, dx: Float, dy: Float) {
            // Note heads (tilted ellipses)
            withTransform({
                translate(dx, dy)
                rotate(-18f, Offset(w * 0.30f, h * 0.76f))
            }) {
                drawOval(color, topLeft = Offset(w * 0.12f, h * 0.66f), size = Size(w * 0.36f, h * 0.23f))
            }
            withTransform({
                translate(dx, dy)
                rotate(-18f, Offset(w * 0.74f, h * 0.70f))
            }) {
                drawOval(color, topLeft = Offset(w * 0.56f, h * 0.60f), size = Size(w * 0.36f, h * 0.23f))
            }
            // Stems
            drawLine(color, Offset(w * 0.44f + dx, h * 0.20f + dy), Offset(w * 0.44f + dx, h * 0.74f + dy), strokeWidth = u * 0.09f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.86f + dx, h * 0.11f + dy), Offset(w * 0.86f + dx, h * 0.68f + dy), strokeWidth = u * 0.09f, cap = StrokeCap.Round)
            // Beam
            val beam = Path().apply {
                moveTo(w * 0.40f + dx, h * 0.20f + dy)
                lineTo(w * 0.90f + dx, h * 0.10f + dy)
                lineTo(w * 0.90f + dx, h * 0.31f + dy)
                lineTo(w * 0.40f + dx, h * 0.41f + dy)
                close()
            }
            drawPath(beam, color)
        }

        note(SDColors.TikTokCyan, -u * 0.035f, 0f)
        note(SDColors.TikTokPink, u * 0.035f, u * 0.012f)
        note(Color.Black, 0f, 0f)
    }
}

@Composable
fun TwitterMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val bird = Path().apply {
            moveTo(w * 0.90f, h * 0.32f)
            cubicTo(w * 0.78f, h * 0.27f, w * 0.70f, h * 0.19f, w * 0.61f, h * 0.15f)
            cubicTo(w * 0.49f, h * 0.29f, w * 0.31f, h * 0.25f, w * 0.17f, h * 0.19f)
            lineTo(w * 0.08f, h * 0.47f)
            cubicTo(w * 0.24f, h * 0.49f, w * 0.30f, h * 0.51f, w * 0.38f, h * 0.55f)
            cubicTo(w * 0.32f, h * 0.71f, w * 0.44f, h * 0.85f, w * 0.62f, h * 0.87f)
            cubicTo(w * 0.84f, h * 0.87f, w * 0.97f, h * 0.67f, w * 0.93f, h * 0.47f)
            cubicTo(w * 0.95f, h * 0.41f, w * 0.93f, h * 0.36f, w * 0.90f, h * 0.32f)
            close()
        }
        drawPath(bird, SDColors.TwitterBlue)
        // Beak
        val beak = Path().apply {
            moveTo(w * 0.88f, h * 0.33f)
            lineTo(w * 1.0f, h * 0.42f)
            lineTo(w * 0.89f, h * 0.48f)
            close()
        }
        drawPath(beak, SDColors.TwitterBlue)
        // Eye
        drawCircle(Color.White, radius = size.minDimension * 0.045f, center = Offset(w * 0.72f, h * 0.35f))
    }
}

@Composable
fun PlatformMark(platform: Platform, selected: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        when (platform) {
            Platform.YOUTUBE -> YouTubeMark(
                modifier = Modifier.fillMaxSize(),
                background = if (selected) Color.White else SDColors.BrandRed,
                foreground = if (selected) SDColors.BrandRed else Color.White
            )

            Platform.FACEBOOK -> FacebookMark(modifier = Modifier.fillMaxSize())
            Platform.INSTAGRAM -> InstagramMark(modifier = Modifier.fillMaxSize())
            Platform.TIKTOK -> TikTokMark(modifier = Modifier.fillMaxSize())
            Platform.TWITTER -> TwitterMark(modifier = Modifier.fillMaxSize())
        }
    }
}
