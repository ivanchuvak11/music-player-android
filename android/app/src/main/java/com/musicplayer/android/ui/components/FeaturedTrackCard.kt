package com.musicplayer.android.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.theme.DarkRefTheme

/**
 * Editorial opening Hero spotlight at the top of Home.
 * Anchors a single Warm Alabaster Primary CTA next to crisp cover art and Serif display title.
 */
@Composable
fun FeaturedSpotlightHero(
    track: AudioTrack,
    isPlaying: Boolean,
    isActiveTrack: Boolean,
    onPlayPause: () -> Unit,
    onExploreSimilar: (() -> Unit)? = null,
    onOpenPlayer: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(22.dp)
    val accent = DarkRefTheme.AccentAmber
    val spotlightGlow = Brush.radialGradient(
        colors = listOf(
            accent.copy(alpha = 0.18f),
            accent.copy(alpha = 0.06f),
            Color.Transparent
        ),
        center = Offset(120f, 120f),
        radius = 520f
    )
    val badgeText = when {
        isPlaying -> "Зараз звучить"
        isActiveTrack -> "Пауза"
        else -> "У центрі уваги"
    }
    val borderColor by animateColorAsState(
        targetValue = if (isPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.52f) else DarkRefTheme.HairlineBorder,
        animationSpec = tween(durationMillis = 220),
        label = "HeroBorderColor"
    )
    val (playInteraction, playScale) = rememberTactilePressScale()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(DarkRefTheme.SurfaceCard)
            .background(spotlightGlow)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = cardShape
            )
            .clickable { (onOpenPlayer ?: onPlayPause)() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TrackArtwork(
            artworkUrl = track.artworkUrl,
            isLiveStream = track.isLiveStream,
            size = 104.dp,
            shape = RoundedCornerShape(14.dp),
            showBorder = true,
            seedHash = track.id.hashCode()
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isPlaying) {
                    LiveEqualizerBars(
                        isPlaying = true,
                        color = accent,
                        width = 11.dp,
                        height = 10.dp
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.80f))
                    )
                }
                Text(
                    text = badgeText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DarkRefTheme.AccentAmber,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(7.dp))

            AnimatedContent(
                targetState = track,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                contentKey = { it.id },
                label = "HeroTrackText"
            ) { displayTrack ->
                Column {
                    Text(
                        text = displayTrack.title,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.3).sp,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = displayTrack.artist,
                        fontSize = 12.5.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Single Dominant Primary CTA (Warm Alabaster pill + tactile spring scale)
                Row(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.PrimaryCtaBg)
                        .clickable(
                            interactionSource = playInteraction,
                            indication = LocalIndication.current
                        ) { onPlayPause() }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = DarkRefTheme.PrimaryCtaFg,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = if (isPlaying) "Пауза" else "Слухати",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkRefTheme.PrimaryCtaFg
                    )
                }

                if (onExploreSimilar != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCardElevated)
                            .border(0.75.dp, DarkRefTheme.HairlineBorder, CircleShape)
                            .clickable { onExploreSimilar() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Схожі треки",
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FeaturedTrackCard(
    track: AudioTrack,
    onPlay: () -> Unit,
    isCurrentTrack: Boolean = false,
    isPlayingThisTrack: Boolean = false,
    modifier: Modifier = Modifier,
    size: Dp = 152.dp
) {
    val artShape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .width(size)
            .clip(artShape)
            .clickable { onPlay() }
    ) {
        // Pure unobstructed square cover art (vinyl sleeve fallback when art missing)
        Box(
            modifier = Modifier
                .size(size)
                .clip(artShape)
                .then(
                    if (isCurrentTrack) {
                        Modifier.border(
                            width = 1.5.dp,
                            color = DarkRefTheme.AccentAmber,
                            shape = artShape
                        )
                    } else {
                        Modifier.border(
                            width = 0.75.dp,
                            color = DarkRefTheme.HairlineBorder,
                            shape = artShape
                        )
                    }
                )
        ) {
            VinylSleeveArtworkPlaceholder(
                seedHash = track.id.hashCode(),
                isLiveStream = track.isLiveStream,
                iconSize = 42.dp
            )

            if (!track.artworkUrl.isNullOrBlank()) {
                val context = LocalContext.current
                val candidates = remember(track.artworkUrl) {
                    buildHighResArtworkCandidates(track.artworkUrl, preferMaxRes = true)
                }
                var candidateIndex by remember(candidates) { mutableStateOf(0) }
                val activeUrl = candidates.getOrElse(candidateIndex) { track.artworkUrl }
                val request = remember(activeUrl) {
                    ImageRequest.Builder(context)
                        .data(activeUrl)
                        .size(900, 900)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }

                AsyncImage(
                    model = request,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    onError = {
                        if (candidateIndex + 1 < candidates.size) {
                            candidateIndex++
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (isPlayingThisTrack) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(DarkRefTheme.AccentAmber)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Грає",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkRefTheme.OnAccent
                    )
                }
            }

            // Compact Play / Pause badge tucked cleanly in bottom-end corner
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(
                        if (isCurrentTrack) DarkRefTheme.PrimaryCtaBg
                        else Color(0xCC111216)
                    )
                    .border(
                        width = 0.75.dp,
                        color = if (isCurrentTrack) Color.Transparent else DarkRefTheme.HairlineBorder,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlayingThisTrack) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlayingThisTrack) "Pause" else "Play",
                    tint = if (isCurrentTrack) DarkRefTheme.PrimaryCtaFg else Color(0xFFF3EFE6),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Editorial metadata cleanly placed BELOW the artwork
        Text(
            text = track.title,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.5.sp,
            color = if (isCurrentTrack) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = track.artist,
            fontSize = 12.sp,
            color = DarkRefTheme.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
