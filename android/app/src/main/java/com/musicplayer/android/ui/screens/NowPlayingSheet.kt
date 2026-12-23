package com.musicplayer.android.ui.screens

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as colorLerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.LrcParser
import com.musicplayer.android.core.audio.LyricsLine
import com.musicplayer.android.core.audio.LyricsSource
import com.musicplayer.android.core.audio.LyricsUiState
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.TrackArtwork
import com.musicplayer.android.ui.components.buildHighResArtworkCandidates
import com.musicplayer.android.ui.components.formatTrackDuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.PageSize
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import com.musicplayer.android.ui.theme.DarkRefTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue
import kotlin.math.max
import kotlin.math.min

private fun extractArtworkAmbientColor(bitmap: Bitmap): Color? {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return null
    var rSum = 0f
    var gSum = 0f
    var bSum = 0f
    var weightSum = 0f
    val stepX = (w / 12).coerceAtLeast(1)
    val stepY = (h / 12).coerceAtLeast(1)

    for (y in 0 until h step stepY) {
        for (x in 0 until w step stepX) {
            val pixel = bitmap.getPixel(x, y)
            val r = ((pixel shr 16) and 0xFF) / 255f
            val g = ((pixel shr 8) and 0xFF) / 255f
            val b = (pixel and 0xFF) / 255f
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val sat = if (maxC > 0.01f) (maxC - minC) / maxC else 0f
            if (luma in 0.12f..0.88f && sat >= 0.14f) {
                val weight = sat * (1f - (luma - 0.5f).absoluteValue)
                rSum += r * weight
                gSum += g * weight
                bSum += b * weight
                weightSum += weight
            }
        }
    }
    if (weightSum <= 0.01f) return null
    var rAvg = (rSum / weightSum).coerceIn(0f, 1f)
    var gAvg = (gSum / weightSum).coerceIn(0f, 1f)
    var bAvg = (bSum / weightSum).coerceIn(0f, 1f)
    // Normalize brightness so the ambient glow always looks refined and legible on dark obsidian
    val peak = max(rAvg, max(gAvg, bAvg)).coerceAtLeast(0.01f)
    val targetPeak = 0.85f
    val boost = (targetPeak / peak).coerceIn(0.8f, 1.8f)
    rAvg = (rAvg * boost).coerceIn(0.22f, 0.92f)
    gAvg = (gAvg * boost).coerceIn(0.22f, 0.92f)
    bAvg = (bAvg * boost).coerceIn(0.22f, 0.92f)
    return Color(rAvg, gAvg, bAvg, 1f)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NowPlayingSheet(
    playbackState: PlaybackState,
    viewModel: MainPlayerViewModel,
    localFavorites: List<AudioTrack>,
    onDismiss: () -> Unit,
    onAddToPlaylist: (AudioTrack) -> Unit
) {
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    // Responsive card size tuned cleanly across compact & large viewports
    val cardSize = (screenWidth * 0.64f).coerceIn(216.dp, 268.dp)
    val horizontalPadding = (screenWidth - cardSize) / 2

    val lastSession = remember { viewModel.getLastPlayedTrack() }
    val activeTrack = playbackState.currentTrack ?: lastSession?.first ?: return
    val totalDuration = if (playbackState.durationMs > 0L) playbackState.durationMs else activeTrack.durationMs

    var userSeekingPosition by remember(activeTrack.id) { mutableStateOf<Float?>(null) }
    var pendingSeekTargetMs by remember(activeTrack.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(pendingSeekTargetMs, playbackState.currentPositionMs, activeTrack.id) {
        val pending = pendingSeekTargetMs ?: return@LaunchedEffect
        if (kotlin.math.abs(playbackState.currentPositionMs - pending) <= 1500L) {
            pendingSeekTargetMs = null
        } else {
            delay(650L)
            pendingSeekTargetMs = null
        }
    }
    val currentPos = userSeekingPosition ?: pendingSeekTargetMs?.toFloat() ?: (
        if (playbackState.currentTrack != null) playbackState.currentPositionMs.toFloat()
        else (lastSession?.second ?: 0L).toFloat()
    )
    val isFav = localFavorites.any { areTrackIdsEqual(it.id, activeTrack.id) }

    // Queue for carousel navigation
    val currentQueue = remember(playbackState.queue, activeTrack) {
        if (playbackState.queue.isNotEmpty()) playbackState.queue else listOf(activeTrack)
    }
    val activeTrackIndex = currentQueue.indexOfFirst { areTrackIdsEqual(it.id, activeTrack.id) }.coerceAtLeast(0)


    val pagerState = key(currentQueue) {
        rememberPagerState(
            initialPage = activeTrackIndex.coerceIn(0, (currentQueue.size - 1).coerceAtLeast(0)),
            pageCount = { currentQueue.size }
        )
    }

    val density = LocalDensity.current
    val isShuffle = playbackState.shuffleModeEnabled
    // Smooth animated exit and entry for left/right peek covers when shuffle button is toggled
    val shuffleExitProgress by animateFloatAsState(
        targetValue = if (isShuffle) 1f else 0f,
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "ShuffleExitProgress"
    )
    var lastTrackId by remember { mutableStateOf(activeTrack.id) }
    var isShufflingAnimation by remember { mutableStateOf(false) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }
    var shuffleRollCovers by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    val wheelProgress = remember { Animatable(0f) }
    val extraSideOffset = remember { Animatable(0f) }
    var showEqualizerDialog by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var showLyricsHint by remember { mutableStateOf(!viewModel.hasSeenLyricsHint()) }
    val audioEffectsState by viewModel.audioEffectsState.collectAsState()
    val sheetScrollState = rememberScrollState()

    LaunchedEffect(showLyrics) {
        viewModel.setLyricsViewVisible(showLyrics)
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.setLyricsViewVisible(false)
        }
    }

    // Smooth 3-phase circular arc roll when track changes under shuffle:
    // Phase 1: Side covers quickly slide in from behind screen edges
    // Phase 2: Carousel rolls along circular arc to target track
    // Phase 3: Remaining side covers slide out past screen edges, leaving active track centered
    LaunchedEffect(activeTrack.id) {
        if (lastTrackId != activeTrack.id) {
            val prevId = lastTrackId
            lastTrackId = activeTrack.id
            if (isShuffle && currentQueue.size > 1 && prevId.isNotBlank()) {
                val prevTrack = currentQueue.firstOrNull { areTrackIdsEqual(it.id, prevId) } ?: activeTrack
                val pool = currentQueue.filter { !areTrackIdsEqual(it.id, activeTrack.id) && !areTrackIdsEqual(it.id, prevTrack.id) }
                val intermediate = if (pool.size >= 2) {
                    pool.shuffled().take(2)
                } else if (pool.isNotEmpty()) {
                    listOf(pool.random(), pool.random())
                } else {
                    listOf(activeTrack, prevTrack)
                }
                val rollList = listOf(prevTrack) + intermediate + listOf(activeTrack)
                shuffleRollCovers = rollList

                val maxShift = with(density) { screenWidth.toPx() * 0.85f }

                try {
                    // 1. Initial state: prevTrack centered (rel=0), side covers placed completely off-screen
                    wheelProgress.snapTo(0f)
                    extraSideOffset.snapTo(maxShift)
                    isShufflingAnimation = true

                    // 2. Entrance: side covers quickly emerge/slide in from behind screen edges
                    extraSideOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                    )

                    // 3. Roll: smoothly spin across the circular arc (center below screen) to target track
                    wheelProgress.animateTo(
                        targetValue = (rollList.size - 1).toFloat(),
                        animationSpec = tween(
                            durationMillis = 620,
                            easing = CubicBezierEasing(0.14f, 0.92f, 0.22f, 1.0f)
                        )
                    )

                    // 4. Exit: remaining side covers smoothly slide out past screen edges, leaving active track centered
                    extraSideOffset.animateTo(
                        targetValue = maxShift,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                    )

                    // 5. Complete and sync Pager
                    if (activeTrackIndex in currentQueue.indices) {
                        isProgrammaticScroll = true
                        try {
                            pagerState.scrollToPage(activeTrackIndex)
                        } finally {
                            isProgrammaticScroll = false
                        }
                    }
                } finally {
                    isShufflingAnimation = false
                    withContext(kotlinx.coroutines.NonCancellable) {
                        extraSideOffset.snapTo(0f)
                    }
                }
            } else {
                if (activeTrackIndex in currentQueue.indices && pagerState.currentPage != activeTrackIndex) {
                    isProgrammaticScroll = true
                    try {
                        pagerState.animateScrollToPage(activeTrackIndex)
                    } finally {
                        isProgrammaticScroll = false
                    }
                }
            }
        }
    }

    // Sync playback when user swipes to a different track in carousel (only when shuffle is off)
    LaunchedEffect(pagerState.settledPage) {
        if (!isShuffle && !isShufflingAnimation && !isProgrammaticScroll && !pagerState.isScrollInProgress && pagerState.currentPage == pagerState.settledPage) {
            val settledIndex = pagerState.settledPage
            if (settledIndex in currentQueue.indices && settledIndex != activeTrackIndex) {
                viewModel.skipToQueueItem(settledIndex)
            }
        }
    }

    val context = LocalContext.current
    var extractedAccent by remember { mutableStateOf<Color?>(null) }

    LaunchedEffect(activeTrack.id, activeTrack.artworkUrl) {
        val rawUrl = activeTrack.artworkUrl?.trim().orEmpty()
        if (rawUrl.isEmpty()) {
            extractedAccent = null
            return@LaunchedEffect
        }
        val candidateUrl = buildHighResArtworkCandidates(rawUrl, preferMaxRes = false).firstOrNull() ?: rawUrl
        val sampledColor = withContext(Dispatchers.IO) {
            try {
                val request = ImageRequest.Builder(context)
                    .data(candidateUrl)
                    .size(24, 24)
                    .allowHardware(false)
                    .build()
                val drawable = context.imageLoader.execute(request).drawable
                val bmp = (drawable as? BitmapDrawable)?.bitmap
                if (bmp != null) extractArtworkAmbientColor(bmp) else null
            } catch (_: Exception) {
                null
            }
        }
        extractedAccent = sampledColor
    }

    val targetPrimaryGlow = extractedAccent?.copy(alpha = 0.25f) ?: DarkRefTheme.AmbientWarmGlow
    val targetSecondaryGlow = extractedAccent?.copy(alpha = 0.11f) ?: DarkRefTheme.AmbientBronzeGlow
    val animatedPrimaryGlow by animateColorAsState(
        targetValue = targetPrimaryGlow,
        animationSpec = tween(durationMillis = 650),
        label = "AmbientPrimaryGlow"
    )
    val animatedSecondaryGlow by animateColorAsState(
        targetValue = targetSecondaryGlow,
        animationSpec = tween(durationMillis = 650),
        label = "AmbientSecondaryGlow"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = DarkRefTheme.BackgroundDark,
        dragHandle = null
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkRefTheme.BackgroundDark)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            animatedPrimaryGlow,
                            animatedSecondaryGlow,
                            Color.Transparent
                        ),
                        center = Offset(x = 540f, y = 320f),
                        radius = 960f
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(sheetScrollState)
                    .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Drag handle pill
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 10.dp)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(DarkRefTheme.TextMuted.copy(alpha = 0.55f))
                )

                // Editorial Top Bar: Collapse | Active Source Pill | Queue Index
                val sourceLabel = when {
                    activeTrack.isLiveStream -> "ПРЯМИЙ ЕФІР"
                    activeTrack.id.startsWith("youtube_") -> "YOUTUBE AUDIO"
                    activeTrack.id.startsWith("soundcloud_") -> "SOUNDCLOUD"
                    activeTrack.isLocal -> "ЛОКАЛЬНЕ АУДІО"
                    else -> "ОФЛАЙН"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCard)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Згорнути",
                            tint = DarkRefTheme.TextPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCard)
                            .border(0.75.dp, DarkRefTheme.HairlineBorder, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = sourceLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.9.sp,
                            color = if (activeTrack.isLiveStream) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary
                        )
                    }

                    Text(
                        text = "${activeTrackIndex + 1} / ${currentQueue.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = DarkRefTheme.TextMuted,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.widthIn(min = 36.dp)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Stage: Album Art Carousel (tap to open lyrics) OR Synchronized Word-by-Word Lyrics
                Crossfade(
                    targetState = showLyrics,
                    animationSpec = tween(durationMillis = 220),
                    label = "NowPlayingStage"
                ) { lyricsVisible ->
                    if (lyricsVisible) {
                        val lyricsState by viewModel.lyricsState.collectAsState()
                        LaunchedEffect(activeTrack.id, playbackState.currentTrack?.id) {
                            if (playbackState.currentTrack != null && viewModel.lyricsState.value is LyricsUiState.Idle) {
                                viewModel.loadLyricsForCurrentTrack(forceRefresh = false)
                            }
                        }
                        LyricsStageCard(
                            trackId = activeTrack.id,
                            lyricsState = lyricsState,
                            playbackPositionMs = playbackState.currentPositionMs,
                            isPlaying = playbackState.isPlaying,
                            isBuffering = playbackState.isBuffering,
                            onLineClick = { line -> viewModel.seekToLyricLine(line) },
                            onNudgeSync = { deltaMs -> viewModel.adjustLyricsSyncOffset(deltaMs) },
                            onResetSync = { viewModel.resetLyricsSyncOffset() },
                            onRefresh = { viewModel.loadLyricsForCurrentTrack(forceRefresh = true) },
                            onClose = { showLyrics = false },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(cardSize + 28.dp)
                                .padding(horizontal = 24.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(cardSize + 28.dp)
                                .clipToBounds(),
                            contentAlignment = Alignment.Center
                        ) {
                    if (isShuffle && isShufflingAnimation && shuffleRollCovers.isNotEmpty()) {
                        val maxShift = with(density) { screenWidth.toPx() * 0.85f }
                        val shiftRatio = (extraSideOffset.value / maxShift.coerceAtLeast(1f)).coerceIn(0f, 1f)

                        // Smooth Circular Arc Wheel Roll (center of circle is below the screen)
                        shuffleRollCovers.forEachIndexed { index, trackItem ->
                            val rel = index - wheelProgress.value
                            // Render covers within angular visible window
                            if (rel.absoluteValue < 2.5f) {
                                val cardStepPx = with(density) { (cardSize * 0.92f).toPx() }
                                val transX = rel * cardStepPx
                                // Center of circle is below screen -> apex is at rel = 0, downward dip as |rel| increases
                                val transY = with(density) { (rel * rel * 24.dp.toPx()) }
                                val rotationDeg = rel * 14f
                                val scale = (1.0f - rel.absoluteValue * 0.10f).coerceIn(0.70f, 1.0f)

                                // Smooth entrance from edges before roll, and exit off-screen after roll
                                val sideDir = (rel / 0.15f).coerceIn(-1f, 1f)
                                val sideShiftX = sideDir * extraSideOffset.value

                                val baseAlpha = (1.0f - (rel.absoluteValue - 0.70f).coerceAtLeast(0f) * 1.6f).coerceIn(0f, 1.0f)
                                val alpha = if (rel.absoluteValue < 0.15f) 1.0f else (baseAlpha * (1f - shiftRatio)).coerceIn(0f, 1.0f)

                                Box(
                                    modifier = Modifier
                                        .size(cardSize)
                                        .graphicsLayer {
                                            translationX = transX + sideShiftX
                                            translationY = transY
                                            rotationZ = rotationDeg
                                            scaleX = scale
                                            scaleY = scale
                                            this.alpha = alpha
                                        }
                                        .clip(RoundedCornerShape(26.dp))
                                        .border(
                                            width = 1.dp,
                                            color = if (index == shuffleRollCovers.lastIndex) DarkRefTheme.AccentMint.copy(alpha = 0.5f) else DarkRefTheme.HairlineBorder,
                                            shape = RoundedCornerShape(26.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    TrackArtwork(
                                        artworkUrl = trackItem.artworkUrl,
                                        isLiveStream = trackItem.isLiveStream,
                                        size = cardSize,
                                        shape = RoundedCornerShape(26.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        HorizontalPager(
                            state = pagerState,
                            key = { page -> "${page}_${currentQueue.getOrNull(page)?.id.orEmpty()}" },
                            pageSize = PageSize.Fixed(cardSize),
                            contentPadding = PaddingValues(horizontal = horizontalPadding),
                            pageSpacing = 16.dp,
                            userScrollEnabled = !isShuffle && shuffleExitProgress == 0f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(cardSize + 28.dp)
                        ) { page ->
                            val track = currentQueue.getOrNull(page) ?: return@HorizontalPager
                            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
                            val scale = lerp(0.85f, 1f, (1f - pageOffset).coerceIn(0f, 1f))

                            val isCurrentPage = page == pagerState.currentPage
                            val isLeftPage = page < pagerState.currentPage
                            val isRightPage = page > pagerState.currentPage
                            val screenWidthPx = with(density) { screenWidth.toPx() }

                            // Smooth slide out to left / right edges when shuffle is turned on; slide back in when turned off
                            val sideSlideX = if (isLeftPage) {
                                -shuffleExitProgress * (screenWidthPx * 0.75f)
                            } else if (isRightPage) {
                                shuffleExitProgress * (screenWidthPx * 0.75f)
                            } else {
                                0f
                            }

                            val baseAlpha = lerp(0.50f, 1f, (1f - pageOffset).coerceIn(0f, 1f))
                            val itemAlpha = if (isCurrentPage) 1f else (baseAlpha * (1f - shuffleExitProgress)).coerceIn(0f, 1f)

                            Box(
                                modifier = Modifier
                                    .size(cardSize)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = sideSlideX
                                        alpha = itemAlpha
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                TrackArtwork(
                                    artworkUrl = track.artworkUrl,
                                    isLiveStream = track.isLiveStream,
                                    size = cardSize,
                                    shape = RoundedCornerShape(26.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(26.dp))
                                        .border(
                                            width = 1.dp,
                                            color = DarkRefTheme.HairlineBorder,
                                            shape = RoundedCornerShape(26.dp)
                                        )
                                        .clickable(enabled = isCurrentPage) {
                                            if (showLyricsHint) {
                                                showLyricsHint = false
                                                viewModel.markLyricsHintSeen()
                                            }
                                            showLyrics = true
                                        }
                                )
                            }
                        }
                    }
                            if (showLyricsHint) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 10.dp)
                                        .clip(CircleShape)
                                        .background(DarkRefTheme.BackgroundDark.copy(alpha = 0.84f))
                                        .border(0.75.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.45f), CircleShape)
                                        .clickable {
                                            showLyricsHint = false
                                            viewModel.markLyricsHintSeen()
                                            showLyrics = true
                                        }
                                        .padding(horizontal = 12.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "Натисніть на обкладинку, щоб побачити текст",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = DarkRefTheme.TextPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                // Controls container with crisp studio margins
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(14.dp))

            // Track Title + Artist (left-aligned) & Favorite (right-aligned) for cleaner visual rhythm
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeTrack.title,
                        fontSize = 21.sp,
                        letterSpacing = (-0.4).sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(
                            iterations = Int.MAX_VALUE,
                            velocity = 28.dp
                        )
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = activeTrack.artist,
                        fontSize = 14.5.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                IconButton(
                    onClick = { viewModel.toggleLocalFavorite(activeTrack) },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCard)
                ) {
                    Icon(
                        imageVector = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (isFav) DarkRefTheme.AccentPink else DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Horizontal progress slider with tabular timestamps
            if (totalDuration > 0L) {
                Slider(
                    value = currentPos.coerceIn(0f, totalDuration.toFloat()),
                    valueRange = 0f..totalDuration.toFloat(),
                    onValueChange = { userSeekingPosition = it },
                    onValueChangeFinished = {
                        userSeekingPosition?.let { target ->
                            val targetMs = target.toLong()
                            pendingSeekTargetMs = targetMs
                            viewModel.seekTo(targetMs)
                        }
                        userSeekingPosition = null
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = DarkRefTheme.PrimaryCtaBg,
                        activeTrackColor = DarkRefTheme.AccentAmber,
                        inactiveTrackColor = DarkRefTheme.HairlineBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val displayedPos = userSeekingPosition?.toLong() ?: pendingSeekTargetMs ?: (
                        if (playbackState.currentTrack != null) playbackState.currentPositionMs
                        else (lastSession?.second ?: 0L)
                    )
                    val remainingMs = (totalDuration - displayedPos).coerceAtLeast(0L)

                    Text(
                        text = formatTrackDuration(displayedPos),
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "-${formatTrackDuration(remainingMs)}",
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(24.dp))
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Transport Controls (Single unmistakable Primary CTA Play/Pause)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { viewModel.playPrevious() },
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = DarkRefTheme.TextPrimary,
                        modifier = Modifier.size(34.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.PrimaryCtaBg)
                        .clickable {
                            if (playbackState.isPlaying) {
                                viewModel.pause()
                            } else {
                                viewModel.play()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = DarkRefTheme.PrimaryCtaFg,
                        modifier = Modifier.size(36.dp)
                    )
                }

                IconButton(
                    onClick = { viewModel.playNext() },
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = DarkRefTheme.TextPrimary,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Sleek Dock Container for Secondary Utilities: Shuffle, Repeat, Equalizer, Add to Playlist, Download
            val isRepeat = playbackState.repeatMode != PlaybackState.REPEAT_MODE_OFF
            val repeatIcon = if (playbackState.repeatMode == PlaybackState.REPEAT_MODE_ONE) {
                Icons.Rounded.RepeatOne
            } else {
                Icons.Rounded.Repeat
            }
            val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsState()
            val isDownloaded = remember(activeTrack.id, downloadedTrackIds) {
                downloadedTrackIds.any { areTrackIdsEqual(it, activeTrack.id) }
            }
            val downloadProgress by viewModel.downloadProgress.collectAsState()
            val activeProgress = downloadProgress[activeTrack.id]

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(DarkRefTheme.SurfaceCard)
                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { viewModel.toggleShuffle() },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isShuffle) DarkRefTheme.AccentAmber.copy(alpha = 0.16f) else Color.Transparent)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (isShuffle) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = { viewModel.cycleRepeatMode() },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isRepeat) DarkRefTheme.AccentAmber.copy(alpha = 0.16f) else Color.Transparent)
                ) {
                    Icon(
                        imageVector = repeatIcon,
                        contentDescription = "Repeat",
                        tint = if (isRepeat) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = { showEqualizerDialog = true },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (audioEffectsState.isEnabled) DarkRefTheme.AccentAmber.copy(alpha = 0.16f) else Color.Transparent)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Equalizer",
                        tint = if (audioEffectsState.isEnabled) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = { onAddToPlaylist(activeTrack) },
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        contentDescription = stringResource(R.string.btn_add_to_playlist),
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(23.dp)
                    )
                }

                val isDownloading = activeProgress != null && activeProgress in 0..99
                val canDownload = !activeTrack.isLocal && !activeTrack.isLiveStream && !isDownloaded && !isDownloading
                IconButton(
                    enabled = canDownload,
                    onClick = { viewModel.downloadTrackToDevice(activeTrack) },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isDownloaded) DarkRefTheme.AccentAmber.copy(alpha = 0.16f) else Color.Transparent)
                ) {
                    if (isDownloading) {
                        CircularProgressIndicator(
                            progress = { (activeProgress ?: 0) / 100f },
                            modifier = Modifier.size(18.dp),
                            color = DarkRefTheme.AccentAmber,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            contentDescription = "Завантажити на пристрій",
                            tint = when {
                                isDownloaded -> DarkRefTheme.AccentAmber
                                canDownload -> DarkRefTheme.TextSecondary
                                else -> DarkRefTheme.TextMuted.copy(alpha = 0.45f)
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }

        if (showEqualizerDialog) {
            EqualizerDialog(
                viewModel = viewModel,
                audioEffectsState = audioEffectsState,
                onDismiss = { showEqualizerDialog = false }
            )
        }
    }
}

@Composable
private fun LyricsStageCard(
    trackId: String,
    lyricsState: LyricsUiState,
    playbackPositionMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onLineClick: (LyricsLine) -> Unit,
    onNudgeSync: (Long) -> Unit = {},
    onResetSync: () -> Unit = {},
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val latestPlayerPosMs by rememberUpdatedState(playbackPositionMs)
    var smoothPosMs by remember(trackId) { mutableLongStateOf(playbackPositionMs) }
    var anchorPosMs by remember(trackId) { mutableLongStateOf(playbackPositionMs) }
    var anchorElapsedMs by remember(trackId) { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }

    // Update monotonic sync anchor whenever ExoPlayer reports a new playback position.
    LaunchedEffect(playbackPositionMs, trackId, isPlaying, isBuffering) {
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        anchorPosMs = playbackPositionMs
        anchorElapsedMs = nowElapsed
        if (!isPlaying || isBuffering || kotlin.math.abs(playbackPositionMs - smoothPosMs) > 650L) {
            smoothPosMs = playbackPositionMs
        }
    }

    // Vsync-driven Phase-Locked Loop (60-120fps) keeping word sweeps silky without drift or IPC jitter.
    LaunchedEffect(trackId, isPlaying, isBuffering) {
        if (!isPlaying || isBuffering) return@LaunchedEffect
        var continuousPos = smoothPosMs.toDouble()
        var lastFrameNs = 0L
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (lastFrameNs == 0L) {
                    lastFrameNs = frameNanos
                    continuousPos = smoothPosMs.toDouble()
                    return@withFrameNanos
                }
                val dtMs = ((frameNanos - lastFrameNs) / 1_000_000.0).coerceIn(0.0, 80.0)
                lastFrameNs = frameNanos

                val elapsedSinceAnchor = (android.os.SystemClock.elapsedRealtime() - anchorElapsedMs)
                    .coerceIn(0L, 900L)
                val targetPos = (anchorPosMs + elapsedSinceAnchor)
                    .coerceIn(latestPlayerPosMs - 100L, latestPlayerPosMs + 900L)
                    .toDouble()
                val drift = targetPos - continuousPos

                if (kotlin.math.abs(drift) > 650.0) {
                    continuousPos = targetPos
                } else {
                    val rate = (1.0 + drift / 140.0).coerceIn(0.88, 1.28)
                    continuousPos += dtMs * rate
                }
                smoothPosMs = continuousPos.toLong().coerceAtLeast(0L)
            }
        }
    }

    // Compensate ~1 Compose frame (15ms) cleanly without letting highlights run ahead of sung words.
    val visualPosMs = remember(smoothPosMs, isPlaying, isBuffering) {
        if (isPlaying && !isBuffering) smoothPosMs + 15L else smoothPosMs
    }

    val activeLineIndex = remember(lyricsState, visualPosMs) {
        if (lyricsState is LyricsUiState.Ready && lyricsState.syncedLines.isNotEmpty()) {
            LrcParser.findActiveLineIndex(lyricsState.syncedLines, visualPosMs)
        } else {
            -1
        }
    }

    LaunchedEffect(activeLineIndex, lyricsState) {
        if (lyricsState is LyricsUiState.Ready && lyricsState.syncedLines.isNotEmpty()) {
            val targetIdx = if (activeLineIndex >= 0) (activeLineIndex - 1).coerceAtLeast(0) else 0
            if (targetIdx < lyricsState.syncedLines.size) {
                listState.animateScrollToItem(targetIdx)
            }
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(DarkRefTheme.SurfaceCard)
            .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(24.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val hasWordTiming = remember(lyricsState) {
                lyricsState is LyricsUiState.Ready && lyricsState.syncedLines.any { it.words.isNotEmpty() }
            }
            val baseBadgeText = when (lyricsState) {
                is LyricsUiState.Ready -> when (lyricsState.source) {
                    LyricsSource.LOCAL_LRC -> if (hasWordTiming) "Караоке • Локальний" else "Локальний .lrc"
                    LyricsSource.LRCLIB_SYNCED -> if (hasWordTiming) "Караоке • LRCLIB" else "Синхронізовано • LRCLIB"
                    LyricsSource.LRCLIB_PLAIN -> "Текст • LRCLIB"
                    LyricsSource.NETEASE_SYNCED -> if (hasWordTiming) "Караоке • NetEase" else "Синхронізовано • NetEase"
                    LyricsSource.NETEASE_PLAIN -> "Текст • NetEase"
                    LyricsSource.LYRICS_OVH_PLAIN -> "Текст • Lyrics.ovh"
                    LyricsSource.CACHE -> if (hasWordTiming) "Караоке • Кеш" else if (lyricsState.syncedLines.isNotEmpty()) "Синхронізовано • Кеш" else "Кеш"
                }
                is LyricsUiState.Loading -> "Пошук тексту..."
                else -> "Текст пісні"
            }
            val badgeText = if (
                lyricsState is LyricsUiState.Ready &&
                lyricsState.isAudioCalibrated &&
                (lyricsState.syncOffsetMs != 0L || kotlin.math.abs(lyricsState.tempoScale - 1.0) > 0.02)
            ) {
                "$baseBadgeText • Авто"
            } else {
                baseBadgeText
            }

            Text(
                text = badgeText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = DarkRefTheme.AccentAmber,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (lyricsState is LyricsUiState.Ready && lyricsState.syncedLines.isNotEmpty()) {
                    val offsetMs = lyricsState.syncOffsetMs
                    val offsetLabel = when {
                        offsetMs == 0L -> "0.0с"
                        offsetMs > 0L -> "+${String.format(java.util.Locale.US, "%.1f", offsetMs / 1000.0)}с"
                        else -> "${String.format(java.util.Locale.US, "%.1f", offsetMs / 1000.0)}с"
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(DarkRefTheme.SurfaceCardElevated)
                            .border(0.75.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onNudgeSync(-500L) }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "-0.5",
                                fontSize = 10.sp,
                                color = DarkRefTheme.TextSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = offsetMs != 0L) { onResetSync() }
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = offsetLabel,
                                fontSize = 10.sp,
                                color = if (offsetMs != 0L) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onNudgeSync(500L) }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "+0.5",
                                fontSize = 10.sp,
                                color = DarkRefTheme.TextSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Оновити текст",
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Повернути обкладинку",
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            when (lyricsState) {
                LyricsUiState.Idle -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = "Текст ще не завантажено",
                            fontSize = 14.sp,
                            color = DarkRefTheme.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
                        ) {
                            Text(
                                text = "Знайти текст",
                                fontSize = 12.sp,
                                color = DarkRefTheme.TextPrimary
                            )
                        }
                    }
                }

                is LyricsUiState.Loading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            color = DarkRefTheme.AccentAmber,
                            strokeWidth = 2.5.dp
                        )
                        Text(
                            text = "Шукаємо текст пісні...",
                            fontSize = 13.sp,
                            color = DarkRefTheme.TextSecondary
                        )
                    }
                }

                is LyricsUiState.Ready -> {
                    when {
                        lyricsState.isInstrumental -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = "Інструментальна композиція",
                                    fontSize = 14.sp,
                                    color = DarkRefTheme.TextSecondary
                                )
                            }
                        }

                        lyricsState.syncedLines.isNotEmpty() -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 12.dp)
                            ) {
                                itemsIndexed(
                                    items = lyricsState.syncedLines,
                                    key = { index, line -> "${index}_${line.timestampMs}" }
                                ) { index, line ->
                                    val isCurrent = index == activeLineIndex
                                    val isPast = activeLineIndex >= 0 && index < activeLineIndex
                                    val rowBackground by animateColorAsState(
                                        targetValue = if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.11f) else Color.Transparent,
                                        animationSpec = tween(durationMillis = 150),
                                        label = "lyricRowBg"
                                    )
                                    val inactiveColor by animateColorAsState(
                                        targetValue = if (isPast) DarkRefTheme.TextMuted.copy(alpha = 0.72f) else DarkRefTheme.TextSecondary,
                                        animationSpec = tween(durationMillis = 160),
                                        label = "lyricInactiveColor"
                                    )

                                    if (isCurrent) {
                                        val nextTs = lyricsState.syncedLines.getOrNull(index + 1)?.timestampMs
                                        val words = remember(line, nextTs) {
                                            LrcParser.getWordsForLine(line, nextTs)
                                        }
                                        val styledLine = remember(words, visualPosMs) {
                                            val upcomingColor = DarkRefTheme.TextSecondary.copy(alpha = 0.56f)
                                            val peakColor = DarkRefTheme.AccentAmber
                                            val sungColor = DarkRefTheme.TextPrimary
                                            buildAnnotatedString {
                                                if (words.isEmpty()) {
                                                    withStyle(
                                                        SpanStyle(
                                                            fontSize = 17.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = sungColor
                                                        )
                                                    ) {
                                                        append(line.text.ifBlank { "♪" })
                                                    }
                                                } else {
                                                    words.forEachIndexed { wIdx, word ->
                                                        if (wIdx > 0 && words[wIdx - 1].trailingSpace) append(" ")
                                                        val wordDur = (word.endMs - word.startMs).coerceAtLeast(70L)
                                                        val leadMs = minOf(15L, wordDur / 8L)
                                                        val attackMs = (wordDur * 0.22f).coerceIn(50f, 115f)
                                                        val rawSweep = ((visualPosMs - (word.startMs - leadMs)).toFloat() / attackMs).coerceIn(0f, 1f)
                                                        val sweep = rawSweep * rawSweep * (3f - 2f * rawSweep)

                                                        val settleStart = word.startMs + (wordDur * 0.60f).toLong()
                                                        val settleDur = (wordDur * 0.35f).coerceIn(90f, 280f)
                                                        val rawSettle = ((visualPosMs - settleStart).toFloat() / settleDur).coerceIn(0f, 1f)
                                                        val settle = rawSettle * rawSettle * (3f - 2f * rawSettle)

                                                        val midBright = colorLerp(peakColor, sungColor, 0.52f)
                                                        val wordColor = when {
                                                            visualPosMs < word.startMs - leadMs -> upcomingColor
                                                            sweep < 1f -> colorLerp(upcomingColor, peakColor, sweep)
                                                            visualPosMs <= word.endMs -> colorLerp(peakColor, midBright, settle)
                                                            else -> {
                                                                val rawTail = ((visualPosMs - word.endMs).toFloat() / 180f).coerceIn(0f, 1f)
                                                                val tailFade = rawTail * rawTail * (3f - 2f * rawTail)
                                                                colorLerp(midBright, sungColor, tailFade)
                                                            }
                                                        }

                                                        withStyle(
                                                            SpanStyle(
                                                                fontSize = 17.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = wordColor
                                                            )
                                                        ) {
                                                            append(word.text)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Text(
                                            text = styledLine,
                                            lineHeight = 25.sp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(rowBackground)
                                                .clickable { onLineClick(line) }
                                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    } else {
                                        Text(
                                            text = line.text.ifBlank { "♪" },
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = inactiveColor,
                                            lineHeight = 23.sp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(rowBackground)
                                                .clickable { onLineClick(line) }
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        !lyricsState.plainLyrics.isNullOrBlank() -> {
                            val scroll = rememberScrollState()
                            Text(
                                text = lyricsState.plainLyrics,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                color = DarkRefTheme.TextPrimary,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scroll)
                            )
                        }

                        else -> {
                            Text(
                                text = "Текст недоступний",
                                fontSize = 14.sp,
                                color = DarkRefTheme.TextSecondary
                            )
                        }
                    }
                }

                is LyricsUiState.NotFound -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = "Текст для цього треку не знайдено",
                            fontSize = 14.sp,
                            color = DarkRefTheme.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
                        ) {
                            Text(
                                text = "Спробувати ще раз",
                                fontSize = 12.sp,
                                color = DarkRefTheme.TextPrimary
                            )
                        }
                    }
                }

                is LyricsUiState.Error -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = lyricsState.message,
                            fontSize = 13.sp,
                            color = DarkRefTheme.AccentPink,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
                        ) {
                            Text(
                                text = "Повторити",
                                fontSize = 12.sp,
                                color = DarkRefTheme.TextPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}
