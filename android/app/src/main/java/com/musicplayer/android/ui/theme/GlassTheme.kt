package com.musicplayer.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object GlassTheme {
    // Cohesive Studio Velvet Obsidian palette (aligned with DarkRefTheme)
    val BackgroundDark = Color(0xFF111216)
    val BackgroundDarkEnd = Color(0xFF171920)
    val AmbientGlow1 = Color(0x26E5955D)
    val AmbientGlow2 = Color(0x186AA6A0)
    val AmbientGlow3 = Color(0x168A5A3B)

    // Tonal surfaces
    val GlassSurface = Color(0x1FF3EFE6)
    val GlassSurfaceDark = Color(0xD91C1F26)
    val GlassSurfaceCard = Color(0xCC232730)
    val GlassSurfaceLight = Color(0x2BF3EFE6)

    // Restrained Accents
    val PrimaryAccent = Color(0xFFE5955D)
    val SecondaryAccent = Color(0xFF6AA6A0)
    val PinkAccent = Color(0xFFE06C75)
    val TextPrimary = Color(0xFFF3EFE6)
    val TextSecondary = Color(0xFFA09E97)

    // Gradients
    val AccentGradient = Brush.horizontalGradient(
        listOf(PrimaryAccent, Color(0xFFF0B384))
    )

    val GlassBorderGradient = Brush.linearGradient(
        listOf(
            Color(0x2CF3EFE6),
            Color(0x14F3EFE6),
            Color(0x06F3EFE6)
        )
    )

    val GlassCardBorder = Brush.verticalGradient(
        listOf(
            Color(0x22F3EFE6),
            Color(0x08F3EFE6)
        )
    )

    val VinylGradient = Brush.radialGradient(
        listOf(
            Color(0xFF282B34),
            Color(0xFF1B1E25),
            Color(0xFF111216)
        )
    )
}

/**
 * Applies a luxurious liquid glass effect with soft border reflection, inner transparency, and optional shadow.
 */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(16.dp),
    backgroundColor: Color = GlassTheme.GlassSurfaceDark,
    borderColor: Brush = GlassTheme.GlassCardBorder,
    borderWidth: Dp = 1.dp,
    elevation: Dp = 0.dp
): Modifier = this
    .then(if (elevation > 0.dp) Modifier.shadow(elevation, shape) else Modifier)
    .clip(shape)
    .background(backgroundColor)
    .border(width = borderWidth, brush = borderColor, shape = shape)
