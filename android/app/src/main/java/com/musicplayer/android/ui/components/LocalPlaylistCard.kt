package com.musicplayer.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.toAudioTrack
import com.musicplayer.android.core.database.LocalPlaylistEntity
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun LocalPlaylistCard(
    playlist: LocalPlaylistEntity,
    viewModel: MainPlayerViewModel,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit,
    onPlayAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tracksFlow = remember(playlist.id) { viewModel.getPlaylistTracks(playlist.id) }
    val tracks by tracksFlow.collectAsState(initial = emptyList())
    val playbackStatusFlow = remember(viewModel) {
        viewModel.playbackState
            .map { it.currentTrack?.id to it.isPlaying }
            .distinctUntilChanged()
    }
    val playbackStatus by playbackStatusFlow.collectAsState(initial = null to false)
    val currentTrackId = playbackStatus.first
    val isPlaybackPlaying = playbackStatus.second
    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "PlaylistExpandArrow"
    )
    val cardShape = RoundedCornerShape(16.dp)
    val cardBgColor by animateColorAsState(
        targetValue = if (isExpanded) DarkRefTheme.SurfaceCardElevated else DarkRefTheme.SurfaceCard,
        animationSpec = tween(200),
        label = "PlaylistCardBg"
    )
    val cardBorderColor by animateColorAsState(
        targetValue = if (isExpanded) DarkRefTheme.AccentAmber.copy(alpha = 0.42f) else DarkRefTheme.HairlineBorder,
        animationSpec = tween(200),
        label = "PlaylistCardBorder"
    )
    val (headerInteraction, headerScale) = rememberTactilePressScale(0.985f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(cardBgColor)
            .border(
                width = 1.dp,
                color = cardBorderColor,
                shape = cardShape
            )
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = headerScale
                    scaleY = headerScale
                }
                .clickable(
                    interactionSource = headerInteraction,
                    indication = LocalIndication.current
                ) { onToggleExpand() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PlaylistCoverCollage(
                    artworkUrls = tracks.mapNotNull { it.artworkUrl?.takeIf { url -> url.isNotBlank() } }.distinct(),
                    size = 48.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playlist.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${tracks.size} ${stringResource(R.string.nav_tracks).lowercase()}",
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (tracks.isNotEmpty()) {
                    val (playInteraction, playScale) = rememberTactilePressScale(0.94f)
                    Surface(
                        onClick = onPlayAll,
                        interactionSource = playInteraction,
                        shape = RoundedCornerShape(20.dp),
                        color = DarkRefTheme.PrimaryCtaBg,
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = playScale
                                scaleY = playScale
                            }
                            .height(34.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = DarkRefTheme.PrimaryCtaFg,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.btn_play_all).removePrefix("▶").trim(),
                                fontSize = 11.5.sp,
                                color = DarkRefTheme.PrimaryCtaFg,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { onDelete() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.btn_delete),
                        tint = DarkRefTheme.AccentPink.copy(alpha = 0.85f),
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCardElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = arrowRotation }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = DarkRefTheme.DividerSubtle)
                Spacer(modifier = Modifier.height(8.dp))

                if (tracks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.empty_playlist_message),
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary
                    )
                } else {
                    tracks.forEach { trackEntity ->
                        val isTrackCurrent = currentTrackId == trackEntity.trackId
                        val isTrackPlaying = isTrackCurrent && isPlaybackPlaying
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (isTrackCurrent) {
                                        if (isPlaybackPlaying) viewModel.pause() else viewModel.play()
                                    } else {
                                        viewModel.playTrack(trackEntity.toAudioTrack())
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = trackEntity.title,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (isTrackCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (isTrackCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = trackEntity.artist,
                                    fontSize = 11.5.sp,
                                    color = DarkRefTheme.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            if (isTrackCurrent) {
                                                if (isPlaybackPlaying) viewModel.pause() else viewModel.play()
                                            } else {
                                                viewModel.playTrack(trackEntity.toAudioTrack())
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isTrackPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isTrackPlaying) "Pause" else "Play",
                                        tint = if (isTrackPlaying || isTrackCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            viewModel.removeTrackFromLocalPlaylist(playlist.id, trackEntity.trackId, trackEntity.id)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove",
                                        tint = DarkRefTheme.AccentPink,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistCoverCollage(
    artworkUrls: List<String>,
    size: androidx.compose.ui.unit.Dp
) {
    val shape = RoundedCornerShape(12.dp)
    when {
        artworkUrls.size >= 4 -> {
            val half = size / 2
            Column(
                modifier = Modifier
                    .size(size)
                    .clip(shape)
                    .background(DarkRefTheme.SurfaceCardElevated)
            ) {
                Row(modifier = Modifier.weight(1f)) {
                    TrackArtwork(artworkUrl = artworkUrls[0], size = half, shape = RoundedCornerShape(0.dp))
                    TrackArtwork(artworkUrl = artworkUrls[1], size = half, shape = RoundedCornerShape(0.dp))
                }
                Row(modifier = Modifier.weight(1f)) {
                    TrackArtwork(artworkUrl = artworkUrls[2], size = half, shape = RoundedCornerShape(0.dp))
                    TrackArtwork(artworkUrl = artworkUrls[3], size = half, shape = RoundedCornerShape(0.dp))
                }
            }
        }
        artworkUrls.isNotEmpty() -> {
            TrackArtwork(
                artworkUrl = artworkUrls.first(),
                size = size,
                shape = shape
            )
        }
        else -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(shape)
                    .background(DarkRefTheme.SurfaceCardElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDescription = null,
                    tint = DarkRefTheme.AccentAmber,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
