package com.musicplayer.android.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.musicplayer.android.ui.theme.DarkRefTheme

/**
 * Hardware-friendly press feedback helper returning an InteractionSource and animated scale.
 * Applied via graphicsLayer { scaleX = s; scaleY = s } for zero relayout overhead.
 */
@Composable
fun rememberTactilePressScale(pressedScale: Float = 0.93f): Pair<MutableInteractionSource, Float> {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = 650f
        ),
        label = "TactilePressScale"
    )
    return interactionSource to scale
}

/**
 * Compact 3-bar audio equalizer meter drawn on a single Canvas (zero child layout nodes).
 * Runs animation loop strictly while [isPlaying] is true; freezes calm when paused.
 */
@Composable
fun LiveEqualizerBars(
    isPlaying: Boolean,
    color: Color = DarkRefTheme.AccentAmber,
    width: Dp = 13.dp,
    height: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    if (isPlaying) {
        val transition = rememberInfiniteTransition(label = "EqBars")
        val bar1 by transition.animateFloat(
            initialValue = 0.28f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 390, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqBar1"
        )
        val bar2 by transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 470, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqBar2"
        )
        val bar3 by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.88f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 330, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqBar3"
        )
        EqualizerBarsCanvas(bar1, bar2, bar3, color, width, height, modifier)
    } else {
        EqualizerBarsCanvas(0.32f, 0.58f, 0.40f, color, width, height, modifier)
    }
}

@Composable
private fun EqualizerBarsCanvas(
    bar1: Float,
    bar2: Float,
    bar3: Float,
    color: Color,
    width: Dp,
    height: Dp,
    modifier: Modifier
) {
    Canvas(modifier = modifier.size(width, height)) {
        val barWidth = size.width / 5f
        val gap = barWidth
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val fractions = floatArrayOf(bar1, bar2, bar3)
        for (i in 0 until 3) {
            val x = i * (barWidth + gap)
            val barH = (size.height * fractions[i]).coerceAtLeast(barWidth)
            val y = size.height - barH
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = radius
            )
        }
    }
}
