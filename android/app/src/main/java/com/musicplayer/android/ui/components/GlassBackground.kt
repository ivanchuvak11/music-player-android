package com.musicplayer.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.musicplayer.android.ui.theme.DarkRefTheme

/**
 * Lightweight studio-grade ambient background with zero real-time GPU blur shaders
 * for silky 60 FPS scrolling even on entry-level devices.
 */
@Composable
fun GlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DarkRefTheme.BackgroundDark)
            .background(
                brush = Brush.radialGradient(
                    colors = listOf(
                        DarkRefTheme.AmbientWarmGlow,
                        DarkRefTheme.AmbientBronzeGlow,
                        Color.Transparent
                    ),
                    center = Offset(x = 180f, y = 120f),
                    radius = 900f
                )
            )
    ) {
        content()
    }
}
