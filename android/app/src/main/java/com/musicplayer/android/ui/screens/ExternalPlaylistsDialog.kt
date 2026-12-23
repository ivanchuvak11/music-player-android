package com.musicplayer.android.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.ExternalPlaylistService
import com.musicplayer.android.core.audio.ExternalPlaylistSource
import com.musicplayer.android.core.audio.ExternalPlaylistSummary
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.TrackArtwork
import com.musicplayer.android.ui.components.TrackItemRow
import com.musicplayer.android.ui.components.rememberTactilePressScale
import com.musicplayer.android.ui.theme.DarkRefTheme

private data class YouTubePlaylistQuickTopic(
    val label: String,
    val query: String
)

private val YOUTUBE_PLAYLIST_TOPICS = listOf(
    YouTubePlaylistQuickTopic("Топ Україна", "українські хіти плейлист"),
    YouTubePlaylistQuickTopic("Новинки 2026", "top hits 2026 music playlist"),
    YouTubePlaylistQuickTopic("Lo-Fi Chill", "lofi hip hop chill beats playlist"),
    YouTubePlaylistQuickTopic("Phonk & Bass", "phonk bass workout playlist"),
    YouTubePlaylistQuickTopic("Рок хіти", "rock classic hits playlist"),
    YouTubePlaylistQuickTopic("Електроніка", "electronic dance edm playlist"),
    YouTubePlaylistQuickTopic("Хіп-хоп", "hip hop rap hits playlist")
)

/**
 * YouTube / YouTube Music playlist explorer and full-list track importer
 * with smooth animated transitions, quick topics, and zero redundant service pickers.
 */
@Composable
fun ExternalPlaylistsDialog(
    viewModel: MainPlayerViewModel,
    favoriteTrackIds: Set<String>,
    onAddTrackToPlaylist: (AudioTrack) -> Unit,
    onPlaySimilar: (AudioTrack) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current

    val searchResults by viewModel.searchedExternalPlaylists.collectAsState()
    val isSearching by viewModel.isSearchingExternalPlaylists.collectAsState()
    val searchError by viewModel.externalPlaylistSearchError.collectAsState()

    val featuredYouTubePlaylists by viewModel.featuredYouTubePlaylists.collectAsState()
    val isLoadingFeatured by viewModel.isLoadingFeaturedPlaylists.collectAsState()

    val openedDetails by viewModel.openedPlaylistDetails.collectAsState()
    val isLoadingOpened by viewModel.isLoadingOpenedPlaylist.collectAsState()
    val openedError by viewModel.openedPlaylistError.collectAsState()

    val curatedPlaylists by viewModel.curatedPlaylists.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()

    var queryInput by remember { mutableStateOf("") }
    var activeTopicLabel by remember { mutableStateOf<String?>(null) }
    val parsedInputRef = remember(queryInput) { ExternalPlaylistService.parsePlaylistUrlOrId(queryInput) }

    LaunchedEffect(Unit) {
        viewModel.loadFeaturedYouTubePlaylistsIfNeeded()
    }

    val (backInteraction, backScale) = rememberTactilePressScale(pressedScale = 0.92f)
    val (closeInteraction, closeScale) = rememberTactilePressScale(pressedScale = 0.92f)

    Dialog(
        onDismissRequest = {
            viewModel.clearOpenedExternalPlaylist()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler(enabled = openedDetails != null) {
            viewModel.clearOpenedExternalPlaylist()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.89f)
                .clip(RoundedCornerShape(24.dp))
                .background(DarkRefTheme.SurfaceCardElevated)
                .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(24.dp))
                .padding(horizontal = 18.dp, vertical = 18.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (openedDetails != null) {
                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    scaleX = backScale
                                    scaleY = backScale
                                }
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(DarkRefTheme.SurfaceCard)
                                .border(1.dp, DarkRefTheme.HairlineBorder, CircleShape)
                                .clickable(
                                    interactionSource = backInteraction,
                                    indication = LocalIndication.current
                                ) { viewModel.clearOpenedExternalPlaylist() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Назад",
                                tint = DarkRefTheme.TextPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                .border(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.30f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (openedDetails != null) {
                                openedDetails!!.summary.title
                            } else {
                                stringResource(R.string.playlist_import_title)
                            },
                            letterSpacing = (-0.4).sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp,
                            color = DarkRefTheme.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (openedDetails != null) {
                                val srcLabel = sourceDisplayLabel(openedDetails!!.summary.source)
                                val author = openedDetails!!.summary.author
                                if (author.isNotBlank()) "$srcLabel — $author" else srcLabel
                            } else {
                                "Пошук колекцій та імпорт за посиланням"
                            },
                            fontSize = 12.sp,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = closeScale
                            scaleY = closeScale
                        }
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCard)
                        .border(1.dp, DarkRefTheme.HairlineBorder, CircleShape)
                        .clickable(
                            interactionSource = closeInteraction,
                            indication = LocalIndication.current
                        ) {
                            viewModel.clearOpenedExternalPlaylist()
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.btn_close),
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            AnimatedContent(
                targetState = openedDetails != null,
                transitionSpec = {
                    val duration = 260
                    if (targetState) {
                        (slideInHorizontally(tween(duration, easing = FastOutSlowInEasing)) { it / 3 } +
                            fadeIn(tween(duration)))
                            .togetherWith(
                                slideOutHorizontally(tween(duration, easing = FastOutSlowInEasing)) { -it / 4 } +
                                    fadeOut(tween(180))
                            )
                    } else {
                        (slideInHorizontally(tween(duration, easing = FastOutSlowInEasing)) { -it / 3 } +
                            fadeIn(tween(duration)))
                            .togetherWith(
                                slideOutHorizontally(tween(duration, easing = FastOutSlowInEasing)) { it / 4 } +
                                    fadeOut(tween(180))
                            )
                    }
                },
                modifier = Modifier.weight(1f),
                label = "PlaylistDialogView"
            ) { isDetailView ->
                val details = openedDetails
                if (isDetailView && details != null) {
                    // ─── DETAIL VIEW ──────────────────────────────────────────────
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(DarkRefTheme.SurfaceCard)
                                .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TrackArtwork(
                                artworkUrl = details.summary.artworkUrl ?: details.tracks.firstOrNull()?.artworkUrl,
                                size = 56.dp,
                                shape = RoundedCornerShape(12.dp),
                                showBorder = true,
                                seedHash = details.summary.id.hashCode()
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = sourceDisplayLabel(details.summary.source),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DarkRefTheme.AccentAmber
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                val loadedCount = details.tracks.size
                                val countText = when {
                                    isLoadingOpened && loadedCount == 0 -> "Завантаження треків…"
                                    loadedCount > 0 -> "$loadedCount ${stringResource(R.string.nav_tracks).lowercase()}"
                                    else -> "${details.summary.trackCount} ${stringResource(R.string.nav_tracks).lowercase()}"
                                }
                                Text(
                                    text = countText,
                                    fontSize = 13.5.sp,
                                    color = DarkRefTheme.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Single Primary CTA ("Грати все") + Secondary Outlined ("Зберегти") + Shuffle icon button
                        val (playAllInteraction, playAllScale) = rememberTactilePressScale(pressedScale = 0.96f)
                        val (shuffleInteraction, shuffleScale) = rememberTactilePressScale(pressedScale = 0.92f)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (details.tracks.isNotEmpty()) {
                                        viewModel.playQueue(details.tracks, 0)
                                    }
                                },
                                enabled = details.tracks.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DarkRefTheme.PrimaryCtaBg,
                                    contentColor = DarkRefTheme.PrimaryCtaFg,
                                    disabledContainerColor = DarkRefTheme.SurfaceCard,
                                    disabledContentColor = DarkRefTheme.TextMuted
                                ),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .graphicsLayer {
                                        scaleX = playAllScale
                                        scaleY = playAllScale
                                    },
                                interactionSource = playAllInteraction
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.btn_play_all).removePrefix("▶").trim(),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    viewModel.saveOpenedPlaylistToLibrary { _, savedTitle ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.playlist_saved_toast, savedTitle),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                enabled = details.tracks.isNotEmpty(),
                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = DarkRefTheme.AccentAmber,
                                    disabledContentColor = DarkRefTheme.TextMuted
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BookmarkAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.playlist_save_to_library),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = if (details.tracks.isNotEmpty()) shuffleScale else 1f
                                        scaleY = if (details.tracks.isNotEmpty()) shuffleScale else 1f
                                    }
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DarkRefTheme.SurfaceCard)
                                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
                                    .clickable(
                                        enabled = details.tracks.isNotEmpty(),
                                        interactionSource = shuffleInteraction,
                                        indication = LocalIndication.current
                                    ) {
                                        viewModel.playQueue(details.tracks.shuffled(), 0)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shuffle,
                                    contentDescription = "Перемішати і грати",
                                    tint = if (details.tracks.isNotEmpty()) DarkRefTheme.TextPrimary else DarkRefTheme.TextMuted,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        when {
                            isLoadingOpened && details.tracks.isEmpty() -> {
                                PlaylistShimmerList(
                                    count = 7,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            !openedError.isNullOrBlank() && details.tracks.isEmpty() -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = openedError!!,
                                        fontSize = 13.sp,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                            }

                            else -> {
                                LazyColumn(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    itemsIndexed(
                                        items = details.tracks,
                                        key = { idx, t -> "${details.summary.id}_${idx}_${t.id}" }
                                    ) { index, track ->
                                        val isCurrent = areTrackIdsEqual(playbackState.currentTrack?.id, track.id)
                                        TrackItemRow(
                                            track = track,
                                            onPlay = { viewModel.playQueue(details.tracks, index) },
                                            isFavorite = track.id in favoriteTrackIds,
                                            isCurrentTrack = isCurrent,
                                            isPlayingThisTrack = isCurrent && playbackState.isPlaying,
                                            onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                            onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                            onPlaySimilar = { onPlaySimilar(track) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // ─── YOUTUBE BROWSER VIEW ─────────────────────────────────────
                    val submitSearchOrUrl = {
                        keyboard?.hide()
                        val q = queryInput.trim()
                        if (q.isNotBlank()) {
                            activeTopicLabel = null
                            val ref = ExternalPlaylistService.parsePlaylistUrlOrId(q)
                            if (ref != null) {
                                viewModel.openExternalPlaylist(urlOrId = ref.canonicalUrl, sourceHint = ref.source)
                            } else {
                                viewModel.searchExternalPlaylists(q)
                            }
                        }
                    }

                    val (ctaInteraction, ctaScale) = rememberTactilePressScale(pressedScale = 0.95f)

                    Column(modifier = Modifier.fillMaxSize()) {
                        // Search + Paste / Clear + Primary CTA
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = queryInput,
                                onValueChange = { newVal ->
                                    queryInput = newVal
                                    activeTopicLabel = null
                                    if (newVal.isBlank()) {
                                        viewModel.searchExternalPlaylists("")
                                    }
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.playlist_search_hint),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        tint = DarkRefTheme.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (queryInput.isNotEmpty()) {
                                        IconButton(onClick = {
                                            queryInput = ""
                                            activeTopicLabel = null
                                            viewModel.searchExternalPlaylists("")
                                        }) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Очистити",
                                                tint = DarkRefTheme.TextMuted,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        IconButton(onClick = {
                                            val clip = clipboard.getText()?.text?.trim().orEmpty()
                                            if (clip.isNotBlank()) {
                                                activeTopicLabel = null
                                                queryInput = clip
                                                val ref = ExternalPlaylistService.parsePlaylistUrlOrId(clip)
                                                if (ref != null) {
                                                    viewModel.openExternalPlaylist(
                                                        urlOrId = ref.canonicalUrl,
                                                        sourceHint = ref.source
                                                    )
                                                } else {
                                                    viewModel.searchExternalPlaylists(clip)
                                                }
                                            } else {
                                                Toast.makeText(context, "Буфер обміну порожній", Toast.LENGTH_SHORT).show()
                                            }
                                        }) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentPaste,
                                                contentDescription = "Вставити посилання",
                                                tint = DarkRefTheme.AccentAmber,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submitSearchOrUrl() }),
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = DarkRefTheme.AccentAmber,
                                    unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                                    focusedTextColor = DarkRefTheme.TextPrimary,
                                    unfocusedTextColor = DarkRefTheme.TextPrimary,
                                    focusedLabelColor = DarkRefTheme.AccentAmber,
                                    unfocusedLabelColor = DarkRefTheme.TextSecondary
                                ),
                                modifier = Modifier.weight(1f)
                            )

                            Button(
                                onClick = submitSearchOrUrl,
                                enabled = queryInput.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DarkRefTheme.PrimaryCtaBg,
                                    contentColor = DarkRefTheme.PrimaryCtaFg,
                                    disabledContainerColor = DarkRefTheme.SurfaceCard,
                                    disabledContentColor = DarkRefTheme.TextMuted
                                ),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                modifier = Modifier
                                    .height(52.dp)
                                    .graphicsLayer {
                                        scaleX = if (queryInput.isNotBlank()) ctaScale else 1f
                                        scaleY = if (queryInput.isNotBlank()) ctaScale else 1f
                                    },
                                interactionSource = ctaInteraction
                            ) {
                                Text(
                                    text = if (parsedInputRef != null) {
                                        stringResource(R.string.playlist_open_url_btn)
                                    } else {
                                        stringResource(R.string.nav_search)
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Quick topic pills for YouTube playlists (single-tap discovery)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(items = YOUTUBE_PLAYLIST_TOPICS, key = { it.label }) { topic ->
                                val isSelected = activeTopicLabel == topic.label
                                val chipBg by animateColorAsState(
                                    targetValue = if (isSelected) {
                                        DarkRefTheme.AccentAmber.copy(alpha = 0.18f)
                                    } else {
                                        DarkRefTheme.SurfaceCard
                                    },
                                    animationSpec = tween(180),
                                    label = "TopicBg"
                                )
                                val chipBorder by animateColorAsState(
                                    targetValue = if (isSelected) DarkRefTheme.AccentAmber else DarkRefTheme.HairlineBorder,
                                    animationSpec = tween(180),
                                    label = "TopicBorder"
                                )
                                val chipText by animateColorAsState(
                                    targetValue = if (isSelected) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                    animationSpec = tween(180),
                                    label = "TopicText"
                                )
                                val (pillInteraction, pillScale) = rememberTactilePressScale(pressedScale = 0.94f)

                                Box(
                                    modifier = Modifier
                                        .graphicsLayer {
                                            scaleX = pillScale
                                            scaleY = pillScale
                                        }
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(chipBg)
                                        .border(1.dp, chipBorder, RoundedCornerShape(12.dp))
                                        .clickable(
                                            interactionSource = pillInteraction,
                                            indication = LocalIndication.current
                                        ) {
                                            keyboard?.hide()
                                            if (isSelected) {
                                                activeTopicLabel = null
                                                queryInput = ""
                                                viewModel.searchExternalPlaylists("")
                                            } else {
                                                activeTopicLabel = topic.label
                                                queryInput = topic.label
                                                viewModel.searchExternalPlaylists(topic.query)
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = topic.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = chipText
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        when {
                            isSearching -> {
                                PlaylistShimmerList(
                                    count = 6,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            searchResults.isNotEmpty() -> {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .animateContentSize()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Результати на YouTube",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        Text(
                                            text = "${searchResults.size} шт.",
                                            fontSize = 12.sp,
                                            color = DarkRefTheme.AccentAmber,
                                            fontWeight = FontWeight.SemiBold,
                                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                        )
                                    }

                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(
                                            items = searchResults,
                                            key = { "${it.source}_${it.id}_${it.url}" }
                                        ) { item ->
                                            ExternalPlaylistSummaryRow(
                                                summary = item,
                                                onClick = { viewModel.openExternalPlaylist(item) }
                                            )
                                        }
                                    }
                                }
                            }

                            !searchError.isNullOrBlank() -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = searchError!!,
                                        fontSize = 13.sp,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                            }

                            else -> {
                                LazyColumn(
                                    modifier = Modifier
                                        .weight(1f)
                                        .animateContentSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    item(key = "yt_featured_header") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Популярне на YouTube",
                                                    letterSpacing = (-0.3).sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 16.sp,
                                                    color = DarkRefTheme.TextPrimary
                                                )
                                                Text(
                                                    text = stringResource(R.string.playlist_empty_results),
                                                    fontSize = 11.5.sp,
                                                    color = DarkRefTheme.TextSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Spacer(modifier = Modifier.width(8.dp))

                                            IconButton(
                                                onClick = { viewModel.loadFeaturedYouTubePlaylistsIfNeeded(force = true) },
                                                enabled = !isLoadingFeatured,
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(DarkRefTheme.SurfaceCard)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = "Оновити плейлисти",
                                                    tint = if (isLoadingFeatured) DarkRefTheme.TextMuted else DarkRefTheme.AccentAmber,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (isLoadingFeatured && featuredYouTubePlaylists.isEmpty()) {
                                        items(count = 4, key = { "featured_shimmer_$it" }) {
                                            ShimmerPlaylistCardPlaceholder()
                                        }
                                    } else {
                                        items(
                                            items = featuredYouTubePlaylists,
                                            key = { "feat_${it.id}_${it.url}" }
                                        ) { item ->
                                            ExternalPlaylistSummaryRow(
                                                summary = item,
                                                onClick = { viewModel.openExternalPlaylist(item) }
                                            )
                                        }
                                    }

                                    item(key = "curated_header") {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.header_curated_playlists),
                                            letterSpacing = (-0.3).sp,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = DarkRefTheme.TextPrimary,
                                            modifier = Modifier.padding(vertical = 2.dp)
                                        )
                                    }
                                    items(items = curatedPlaylists, key = { "cur_${it.id}" }) { curated ->
                                        val (curatedInteraction, curatedScale) = rememberTactilePressScale(pressedScale = 0.97f)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .graphicsLayer {
                                                    scaleX = curatedScale
                                                    scaleY = curatedScale
                                                }
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(DarkRefTheme.SurfaceCard)
                                                .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
                                                .clickable(
                                                    interactionSource = curatedInteraction,
                                                    indication = LocalIndication.current
                                                ) { viewModel.openCuratedPlaylistDetails(curated) }
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                TrackArtwork(
                                                    artworkUrl = curated.coverUrl,
                                                    size = 48.dp,
                                                    shape = RoundedCornerShape(12.dp)
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = curated.title,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = DarkRefTheme.TextPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = curated.description,
                                                        fontSize = 11.5.sp,
                                                        color = DarkRefTheme.TextSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                                contentDescription = null,
                                                tint = DarkRefTheme.AccentAmber,
                                                modifier = Modifier.size(20.dp)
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
    }
}

@Composable
private fun ExternalPlaylistSummaryRow(
    summary: ExternalPlaylistSummary,
    onClick: () -> Unit
) {
    val (interactionSource, pressScale) = rememberTactilePressScale(pressedScale = 0.97f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(DarkRefTheme.SurfaceCard)
            .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TrackArtwork(
            artworkUrl = summary.artworkUrl,
            size = 50.dp,
            shape = RoundedCornerShape(11.dp),
            showBorder = true,
            seedHash = summary.url.hashCode()
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = summary.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = DarkRefTheme.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            val countSuffix = if (summary.trackCount > 0) " — ${summary.trackCount} тр." else ""
            Text(
                text = "${summary.author.ifBlank { sourceDisplayLabel(summary.source) }}$countSuffix",
                fontSize = 11.5.sp,
                color = DarkRefTheme.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(DarkRefTheme.SurfaceCardElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = DarkRefTheme.AccentAmber,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun PlaylistShimmerList(
    count: Int,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(count = count) {
            ShimmerPlaylistCardPlaceholder()
        }
    }
}

@Composable
private fun ShimmerPlaylistCardPlaceholder() {
    val transition = rememberInfiniteTransition(label = "PlaylistShimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 760, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ShimmerAlpha"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DarkRefTheme.SurfaceCard)
            .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(DarkRefTheme.SurfaceCardElevated.copy(alpha = alpha))
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(13.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(DarkRefTheme.SurfaceCardElevated.copy(alpha = alpha))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(DarkRefTheme.SurfaceCardElevated.copy(alpha = alpha * 0.8f))
            )
        }
    }
}

private fun sourceDisplayLabel(source: String): String {
    return when (source.lowercase()) {
        ExternalPlaylistSource.CURATED.id -> "Добірка"
        ExternalPlaylistSource.SOUNDCLOUD.id -> "SoundCloud"
        else -> "YouTube"
    }
}
