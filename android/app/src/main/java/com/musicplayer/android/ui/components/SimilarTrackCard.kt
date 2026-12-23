package com.musicplayer.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.theme.DarkRefTheme

/**
 * Unboxed Quick-Pick track row for the 3-row horizontal "Similar by context" grid.
 * Sits directly on the Velvet Obsidian canvas without heavy card borders or stickers.
 */
@Composable
fun ContextSimilarTrackRow(
    track: AudioTrack,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    showDivider: Boolean,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDownload: () -> Unit,
    isDownloaded: Boolean = false,
    modifier: Modifier = Modifier
) {
    val rowShape = RoundedCornerShape(12.dp)
    val sourceDotColor = when {
        track.id.startsWith("youtube_") -> DarkRefTheme.AccentPink
        track.id.startsWith("soundcloud_") -> DarkRefTheme.AccentAmber
        else -> DarkRefTheme.TextMuted
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(if (isCurrentTrack) DarkRefTheme.SurfaceCard else Color.Transparent)
                .clickable { onPlay() }
                .padding(horizontal = if (isCurrentTrack) 8.dp else 2.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(contentAlignment = Alignment.Center) {
                TrackArtwork(
                    artworkUrl = track.artworkUrl,
                    isLiveStream = track.isLiveStream,
                    size = 54.dp,
                    shape = RoundedCornerShape(10.dp),
                    seedHash = track.id.hashCode()
                )
                if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xA6111216)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = DarkRefTheme.artworkOverlayTint(),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    fontSize = 14.5.sp,
                    fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isCurrentTrack) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(sourceDotColor)
                    )
                    Text(
                        text = track.artist,
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onDownload() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                    contentDescription = if (isDownloaded) "Завантажено на пристрій" else "Завантажити на пристрій",
                    tint = if (isDownloaded) DarkRefTheme.AccentAmber else DarkRefTheme.TextMuted,
                    modifier = Modifier.size(17.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onToggleFavorite() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Улюблене",
                    tint = if (isFavorite) DarkRefTheme.AccentPink else DarkRefTheme.TextMuted,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        if (showDivider && !isCurrentTrack) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 66.dp, end = 4.dp)
                    .height(0.6.dp)
                    .background(DarkRefTheme.DividerSubtle)
            )
        }
    }
}

/**
 * SimilarTrackCard — retained for compatibility.
 */
@Composable
fun SimilarTrackCard(
    track: AudioTrack,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDownload: () -> Unit,
    isDownloaded: Boolean = false,
    modifier: Modifier = Modifier
) {
    ContextSimilarTrackRow(
        track = track,
        isCurrentTrack = isCurrentTrack,
        isPlaying = isPlaying,
        isFavorite = isFavorite,
        showDivider = false,
        onPlay = onPlay,
        onToggleFavorite = onToggleFavorite,
        onDownload = onDownload,
        isDownloaded = isDownloaded,
        modifier = modifier
    )
}
