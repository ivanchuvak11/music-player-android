package com.musicplayer.android.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun MiniPlayer(
    playbackState: PlaybackState,
    currentOrRememberedTrack: AudioTrack?,
    rememberedPosition: Long,
    isSleepTimerActive: Boolean,
    sleepTimerRemainingSeconds: Long,
    onExpandNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    isFavorite: Boolean,
    modifier: Modifier = Modifier
) {
    if (currentOrRememberedTrack == null) return

    val totalDuration = if (playbackState.durationMs > 0L) playbackState.durationMs else currentOrRememberedTrack.durationMs
    val currentPos = if (playbackState.currentTrack != null) playbackState.currentPositionMs else rememberedPosition
    val progressFraction = if (totalDuration > 0L) (currentPos.toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f) else 0f
    val dockShape = RoundedCornerShape(20.dp)
    val dockGradient = Brush.linearGradient(
        colors = listOf(
            DarkRefTheme.SurfaceCardElevated,
            DarkRefTheme.SurfaceCard
        )
    )
    val swipeThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    var horizontalDragAccum by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(dockShape)
            .background(dockGradient)
            .border(
                width = 1.dp,
                color = if (playbackState.isPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.42f) else DarkRefTheme.HairlineBorder,
                shape = dockShape
            )
            .pointerInput(onPrevious, onNext) {
                detectHorizontalDragGestures(
                    onDragStart = { horizontalDragAccum = 0f },
                    onDragEnd = {
                        if (horizontalDragAccum <= -swipeThresholdPx) {
                            onNext()
                        } else if (horizontalDragAccum >= swipeThresholdPx) {
                            onPrevious()
                        }
                        horizontalDragAccum = 0f
                    },
                    onDragCancel = { horizontalDragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        horizontalDragAccum += dragAmount
                    }
                )
            }
            .clickable { onExpandNowPlaying() }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Crisp Album art
                TrackArtwork(
                    artworkUrl = currentOrRememberedTrack.artworkUrl,
                    isLiveStream = currentOrRememberedTrack.isLiveStream,
                    size = 44.dp,
                    shape = RoundedCornerShape(12.dp),
                    showBorder = true,
                    seedHash = currentOrRememberedTrack.id.hashCode()
                )

                Spacer(modifier = Modifier.width(10.dp))

                // Track Title & Artist (swipe-for-prev/next ergonomics preserved)
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currentOrRememberedTrack.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            letterSpacing = (-0.2).sp,
                            color = DarkRefTheme.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isSleepTimerActive && sleepTimerRemainingSeconds > 0L) {
                            val timerLabel = if (sleepTimerRemainingSeconds < 60L) {
                                "< 1m"
                            } else {
                                "${(sleepTimerRemainingSeconds + 59L) / 60L}m"
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = timerLabel,
                                fontSize = 11.sp,
                                color = DarkRefTheme.AccentAmber,
                                fontWeight = FontWeight.SemiBold,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (playbackState.isPlaying) {
                            LiveEqualizerBars(
                                isPlaying = true,
                                color = DarkRefTheme.AccentAmber,
                                width = 10.dp,
                                height = 9.dp
                            )
                        }
                        Text(
                            text = currentOrRememberedTrack.artist,
                            fontSize = 12.sp,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                // Compact Favorite button (34dp)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onToggleFavorite() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) DarkRefTheme.AccentPink else DarkRefTheme.TextMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }

                // Explicit Previous button (34dp)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onPrevious() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }

                Spacer(modifier = Modifier.width(2.dp))

                // Single Primary CTA: Alabaster Play / Pause Circle with tactile spring press (38dp)
                val (miniPlayInteraction, miniPlayScale) = rememberTactilePressScale()
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = miniPlayScale
                            scaleY = miniPlayScale
                        }
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.PrimaryCtaBg)
                        .clickable(
                            interactionSource = miniPlayInteraction,
                            indication = LocalIndication.current
                        ) { onTogglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = DarkRefTheme.PrimaryCtaFg,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(2.dp))

                // Compact Next button (34dp)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onNext() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            // Clean inset progress hairline along the bottom edge
            if (totalDuration > 0L) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = DarkRefTheme.AccentAmber,
                    trackColor = DarkRefTheme.DividerSubtle
                )
            }
        }
    }
}
