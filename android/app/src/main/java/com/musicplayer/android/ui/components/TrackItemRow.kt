package com.musicplayer.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun TrackItemRow(
    track: AudioTrack,
    onPlay: () -> Unit,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    isFavorite: Boolean = false,
    isDownloaded: Boolean = false,
    isCurrentTrack: Boolean = false,
    isPlayingThisTrack: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onToggleSelect: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onPlaySimilar: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onTrackCardClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isRowActive = isSelected || isCurrentTrack || isPlayingThisTrack
    val rowShape = RoundedCornerShape(14.dp)
    var showActionMenu by remember { mutableStateOf(false) }

    val (rowInteraction, rowScale) = rememberTactilePressScale(0.985f)
    val rowBg by animateColorAsState(
        targetValue = if (isRowActive) DarkRefTheme.SurfaceCard else Color.Transparent,
        animationSpec = tween(180),
        label = "TrackRowBg"
    )
    val rowBorder by animateColorAsState(
        targetValue = if (isRowActive) {
            DarkRefTheme.AccentAmber.copy(alpha = if (isPlayingThisTrack) 0.45f else 0.25f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "TrackRowBorder"
    )
    val rowHorizPadding by animateDpAsState(
        targetValue = if (isRowActive) 10.dp else 2.dp,
        animationSpec = tween(180),
        label = "TrackRowPadding"
    )
    val titleColor by animateColorAsState(
        targetValue = if (isCurrentTrack) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
        animationSpec = tween(180),
        label = "TrackTitleColor"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = rowScale
                    scaleY = rowScale
                }
                .clip(rowShape)
                .background(rowBg)
                .border(
                    width = 1.dp,
                    color = rowBorder,
                    shape = rowShape
                )
                .clickable(
                    interactionSource = rowInteraction,
                    indication = LocalIndication.current
                ) {
                    if (isSelectionMode && onToggleSelect != null) {
                        onToggleSelect()
                    } else if (onTrackCardClick != null) {
                        onTrackCardClick()
                    } else {
                        onPlay()
                    }
                }
                .padding(horizontal = rowHorizPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect?.invoke() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = DarkRefTheme.AccentAmber,
                        checkmarkColor = DarkRefTheme.OnAccent,
                        uncheckedColor = DarkRefTheme.TextMuted
                    )
                )
                Spacer(modifier = Modifier.width(6.dp))
            }

            // Cover thumbnail with subtle playing indicator only on the active track
            Box(contentAlignment = Alignment.Center) {
                TrackArtwork(
                    artworkUrl = track.artworkUrl,
                    isLiveStream = track.isLiveStream,
                    size = 48.dp,
                    shape = RoundedCornerShape(10.dp),
                    seedHash = track.id.hashCode()
                )
                if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xA6111216)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isPlayingThisTrack) {
                            LiveEqualizerBars(
                                isPlaying = true,
                                color = DarkRefTheme.artworkOverlayTint(),
                                width = 18.dp,
                                height = 16.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = DarkRefTheme.artworkOverlayTint(),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Title and Artist
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    fontWeight = if (isRowActive) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 14.5.sp,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val sourceLabel = when {
                    track.id.startsWith("youtube_") -> "YouTube"
                    track.id.startsWith("soundcloud_") -> "SoundCloud"
                    else -> null
                }
                val durationPart = if (track.durationMs > 0L) "  ·  ${formatTrackDuration(track.durationMs)}" else ""
                val subtitle = if (sourceLabel != null) {
                    "${track.artist}  —  $sourceLabel$durationPart"
                } else {
                    "${track.artist}$durationPart"
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isDownloaded) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(DarkRefTheme.AccentCyan.copy(alpha = 0.14f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DownloadDone,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentCyan,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "Офлайн",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.AccentCyan,
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!isSelectionMode) {
                Spacer(modifier = Modifier.width(4.dp))

                // Lightweight Favorite tap box with one-shot GPU spring bounce
                if (onToggleFavorite != null) {
                    val heartScale = remember(track.id) { Animatable(1f) }
                    var hasInitializedFavorite by remember(track.id) { mutableStateOf(false) }
                    LaunchedEffect(track.id, isFavorite) {
                        if (!hasInitializedFavorite) {
                            hasInitializedFavorite = true
                        } else if (isFavorite) {
                            heartScale.animateTo(1.26f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium))
                            heartScale.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessLow))
                        } else {
                            heartScale.animateTo(0.88f, tween(90))
                            heartScale.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessLow))
                        }
                    }
                    val heartTint by animateColorAsState(
                        targetValue = if (isFavorite) DarkRefTheme.AccentPink else DarkRefTheme.TextMuted,
                        animationSpec = tween(180),
                        label = "HeartTint"
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { onToggleFavorite() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = heartTint,
                            modifier = Modifier
                                .size(20.dp)
                                .graphicsLayer {
                                    scaleX = heartScale.value
                                    scaleY = heartScale.value
                                }
                        )
                    }
                }

                val hasExtraActions = onPlaySimilar != null || onAddToPlaylist != null || onDelete != null
                if (hasExtraActions) {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { showActionMenu = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "Дії",
                                tint = DarkRefTheme.TextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        if (showActionMenu) {
                            DropdownMenu(
                                expanded = true,
                                onDismissRequest = { showActionMenu = false },
                                modifier = Modifier.background(DarkRefTheme.SurfaceCardElevated)
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isPlayingThisTrack) "Пауза" else "Відтворити",
                                            color = DarkRefTheme.TextPrimary,
                                            fontSize = 13.sp
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isPlayingThisTrack) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = DarkRefTheme.AccentAmber,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        showActionMenu = false
                                        onPlay()
                                    }
                                )
                                if (onPlaySimilar != null) {
                                    DropdownMenuItem(
                                        text = { Text("Схожі пісні", color = DarkRefTheme.TextPrimary, fontSize = 13.sp) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                tint = DarkRefTheme.AccentAmber,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            showActionMenu = false
                                            onPlaySimilar()
                                        }
                                    )
                                }
                                if (onAddToPlaylist != null) {
                                    DropdownMenuItem(
                                        text = { Text("Додати до плейліста", color = DarkRefTheme.TextPrimary, fontSize = 13.sp) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                                contentDescription = null,
                                                tint = DarkRefTheme.TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            showActionMenu = false
                                            onAddToPlaylist()
                                        }
                                    )
                                }
                                if (onDelete != null) {
                                    HorizontalDivider(color = DarkRefTheme.DividerSubtle)
                                    DropdownMenuItem(
                                        text = { Text("Видалити з пристрою", color = DarkRefTheme.AccentPink, fontSize = 13.sp, fontWeight = FontWeight.Medium) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = null,
                                                tint = DarkRefTheme.AccentPink,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            showActionMenu = false
                                            onDelete()
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.PrimaryCtaBg)
                            .clickable { onPlay() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlayingThisTrack) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlayingThisTrack) "Pause" else "Play",
                            tint = DarkRefTheme.PrimaryCtaFg,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        if (!isRowActive) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 62.dp, end = 2.dp)
                    .height(0.75.dp)
                    .background(DarkRefTheme.DividerSubtle)
            )
        }
    }
}
