package com.musicplayer.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.ui.theme.DarkRefTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * Frameless floating 3-layer acoustic wave hero directly integrated on the background canvas
 * (no bordered box container, no fixed "Моя хвиля" label).
 * Frame-paced loop exits once paused and settled so idle battery/GPU load is zero.
 */
@Composable
fun MyWaveHeroCard(
    trackTitle: String,
    trackArtist: String?,
    isPlaying: Boolean,
    animateWave: Boolean = true,
    onPlayPause: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var wavePhase by remember { mutableFloatStateOf(0.8f) }
    var waveAmp by remember { mutableFloatStateOf(if (isPlaying) 1f else 0.24f) }
    val wavePaths = remember { List(6) { Path() } }

    LaunchedEffect(isPlaying, animateWave) {
        if (!animateWave) {
            waveAmp = if (isPlaying) 0.58f else 0.24f
            return@LaunchedEffect
        }
        var lastNanos = 0L
        val targetAmp = if (isPlaying) 1f else 0.24f
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos == 0L) 0.016f
                else ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = frameNanos

                val ampRate = if (isPlaying) 4.2f else 3.4f
                waveAmp += (targetAmp - waveAmp) * (dt * ampRate).coerceAtMost(1f)

                val speed = if (isPlaying) 2.4f else 0.65f
                wavePhase = (wavePhase + dt * speed) % (1000f * PI.toFloat())
            }
            if (!isPlaying && abs(waveAmp - targetAmp) < 0.008f) {
                waveAmp = targetAmp
                break
            }
        }
    }

    val heroInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val (ctaInteraction, ctaScale) = rememberTactilePressScale(0.91f)
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val heroHeight = if (isLandscape) {
        132.dp
    } else {
        (configuration.screenHeightDp.dp * 0.185f).coerceIn(132.dp, 184.dp)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight)
            .clickable(
                interactionSource = heroInteraction,
                indication = LocalIndication.current,
                onClick = onOpenPlayer
            )
    ) {
        // Frameless radial spotlight + open horizon waves fading cleanly on all outer edges
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            val w = size.width
            val h = size.height

            val glowAlpha = 0.14f + 0.22f * waveAmp
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        DarkRefTheme.AccentAmber.copy(alpha = glowAlpha),
                        DarkRefTheme.AccentAmber.copy(alpha = glowAlpha * 0.28f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.50f, h * 0.52f),
                    radius = maxOf(w * 0.58f, h * 1.15f)
                ),
                center = Offset(w * 0.50f, h * 0.52f),
                radius = maxOf(w * 0.58f, h * 1.15f)
            )

            // Rises noticeably higher when active playback runs; stays calm & visible on pause
            val baseHeightFactor = 0.67f - 0.17f * waveAmp
            val steps = (w / 9.dp.toPx()).toInt().coerceIn(32, 72)
            val dx = w / steps

            fun drawWaveLayer(
                fillIdx: Int,
                strokeIdx: Int,
                phaseOffset: Float,
                freq: Float,
                ampHeightRatio: Float,
                yShiftHeightRatio: Float,
                fillBrush: Brush,
                strokeBrush: Brush,
                strokeWidthDp: Float
            ) {
                val fillPath = wavePaths[fillIdx].apply { reset() }
                val linePath = wavePaths[strokeIdx].apply { reset() }
                val ampPx = h * ampHeightRatio * (0.38f + 0.62f * waveAmp)
                val baseY = h * baseHeightFactor + h * yShiftHeightRatio

                fillPath.moveTo(0f, h)
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val x = i * dx
                    // Clamp sin >= 0 because sin(PI.toFloat()) is -8.7e-8f in IEEE-754, which would make pow() -> NaN
                    val edgeTaper = sin(t * PI.toFloat()).coerceAtLeast(0f).pow(0.65f)
                    val primary = sin(t * freq * 2f * PI.toFloat() + wavePhase + phaseOffset)
                    val secondary = 0.36f * sin(t * (freq * 1.9f) * 2f * PI.toFloat() - wavePhase * 0.72f + phaseOffset)
                    val rawY = baseY + (primary + secondary) * ampPx * edgeTaper
                    val y = (if (rawY.isFinite()) rawY else baseY).coerceIn(h * 0.18f, h * 0.94f)
                    if (i == 0) {
                        fillPath.lineTo(x, y)
                        linePath.moveTo(x, y)
                    } else {
                        fillPath.lineTo(x, y)
                        linePath.lineTo(x, y)
                    }
                }
                fillPath.lineTo(w, h)
                fillPath.close()

                drawPath(path = fillPath, brush = fillBrush)
                drawPath(
                    path = linePath,
                    brush = strokeBrush,
                    style = Stroke(width = strokeWidthDp.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            val layerGain = 0.72f + 0.28f * waveAmp

            drawWaveLayer(
                fillIdx = 0,
                strokeIdx = 1,
                phaseOffset = 0.0f,
                freq = 1.35f,
                ampHeightRatio = 0.112f,
                yShiftHeightRatio = -0.052f,
                fillBrush = Brush.verticalGradient(
                    colors = listOf(
                        DarkRefTheme.AccentAmber.copy(alpha = 0.14f * layerGain),
                        Color.Transparent
                    ),
                    startY = h * 0.34f,
                    endY = h
                ),
                strokeBrush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.12f to DarkRefTheme.AccentAmber.copy(alpha = 0.38f * layerGain),
                    0.88f to DarkRefTheme.AccentAmber.copy(alpha = 0.38f * layerGain),
                    1.00f to Color.Transparent
                ),
                strokeWidthDp = 1.4f
            )

            drawWaveLayer(
                fillIdx = 2,
                strokeIdx = 3,
                phaseOffset = 1.85f,
                freq = 1.75f,
                ampHeightRatio = 0.145f,
                yShiftHeightRatio = 0.007f,
                fillBrush = Brush.verticalGradient(
                    colors = listOf(
                        DarkRefTheme.AccentAmber.copy(alpha = 0.22f * layerGain),
                        Color.Transparent
                    ),
                    startY = h * 0.40f,
                    endY = h
                ),
                strokeBrush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.10f to DarkRefTheme.AccentAmber.copy(alpha = 0.78f * layerGain),
                    0.90f to DarkRefTheme.AccentAmber.copy(alpha = 0.78f * layerGain),
                    1.00f to Color.Transparent
                ),
                strokeWidthDp = 2.0f
            )

            drawWaveLayer(
                fillIdx = 4,
                strokeIdx = 5,
                phaseOffset = 3.45f,
                freq = 1.15f,
                ampHeightRatio = 0.105f,
                yShiftHeightRatio = 0.079f,
                fillBrush = Brush.verticalGradient(
                    colors = listOf(
                        DarkRefTheme.AccentAmber.copy(alpha = 0.26f * layerGain),
                        Color.Transparent
                    ),
                    startY = h * 0.48f,
                    endY = h
                ),
                strokeBrush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.14f to DarkRefTheme.TextPrimary.copy(alpha = 0.65f * layerGain),
                    0.86f to DarkRefTheme.TextPrimary.copy(alpha = 0.65f * layerGain),
                    1.00f to Color.Transparent
                ),
                strokeWidthDp = 1.6f
            )

            // Dissolve left/right/bottom wave fills completely so zero rectangular seam ever appears
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.12f to Color.Black,
                    0.88f to Color.Black,
                    1.00f to Color.Transparent
                ),
                blendMode = BlendMode.DstIn
            )
            drawRect(
                brush = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.16f to Color.Black,
                    0.78f to Color.Black,
                    1.00f to Color.Transparent
                ),
                blendMode = BlendMode.DstIn
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCard.copy(alpha = 0.86f))
                        .border(
                            0.75.dp,
                            DarkRefTheme.AccentAmber.copy(alpha = if (isPlaying) 0.55f else 0.30f),
                            CircleShape
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isPlaying) {
                        LiveEqualizerBars(
                            isPlaying = true,
                            color = DarkRefTheme.AccentAmber,
                            width = 10.dp,
                            height = 9.dp
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(DarkRefTheme.AccentAmber)
                        )
                    }
                    Text(
                        text = if (isPlaying) "ГРАЄ ЗАРАЗ" else "НА ПАУЗІ",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        color = DarkRefTheme.AccentAmber
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (isPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.16f)
                            else DarkRefTheme.SurfaceCard.copy(alpha = 0.72f)
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isPlaying) "ACTIVE" else "IDLE",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPlaying) DarkRefTheme.AccentAmber else DarkRefTheme.TextMuted
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trackTitle,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!trackArtist.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = trackArtist,
                            fontSize = 13.sp,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = ctaScale
                            scaleY = ctaScale
                        }
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.PrimaryCtaBg)
                        .semantics { contentDescription = if (isPlaying) "Pause" else "Play" }
                        .clickable(
                            interactionSource = ctaInteraction,
                            indication = LocalIndication.current,
                            onClick = onPlayPause
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = DarkRefTheme.PrimaryCtaFg,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}
