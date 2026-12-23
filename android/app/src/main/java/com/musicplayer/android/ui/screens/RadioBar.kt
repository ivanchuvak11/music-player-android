package com.musicplayer.android.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.network.RadioStationDto
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.LiveEqualizerBars
import com.musicplayer.android.ui.components.rememberTactilePressScale
import com.musicplayer.android.ui.theme.DarkRefTheme
import java.util.Locale
import kotlin.math.roundToInt

internal const val FM_MIN_MHZ = 88.4f
internal const val FM_MAX_MHZ = 107.6f

internal fun stationIndexToFraction(index: Int, stationCount: Int): Float {
    if (stationCount <= 1) return 0f
    return (index.coerceIn(0, stationCount - 1).toFloat() / (stationCount - 1).toFloat()).coerceIn(0f, 1f)
}

internal fun fractionToStationIndex(fraction: Float, stationCount: Int): Int {
    if (stationCount <= 1) return 0
    return (fraction.coerceIn(0f, 1f) * (stationCount - 1)).roundToInt().coerceIn(0, stationCount - 1)
}

internal fun fractionToFmMhz(fraction: Float): Float {
    val clamped = fraction.coerceIn(0f, 1f)
    return FM_MIN_MHZ + clamped * (FM_MAX_MHZ - FM_MIN_MHZ)
}

internal fun formatFmMhz(mhz: Float): String {
    val clamped = mhz.coerceIn(FM_MIN_MHZ, FM_MAX_MHZ)
    return "${String.format(Locale.US, "%.1f", clamped)} FM"
}

internal fun formatFmFrequencyForStation(index: Int, stationCount: Int): String =
    formatFmMhz(fractionToFmMhz(stationIndexToFraction(index, stationCount)))

@Composable
fun RadioBar(
    stations: List<RadioStationDto>,
    currentRadioIndex: Int,
    currentTrack: AudioTrack?,
    isPlaying: Boolean,
    viewModel: MainPlayerViewModel,
    onRadioIndexChange: (Int) -> Unit,
    playOnlineSafely: (() -> Unit) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val safeIndex = currentRadioIndex.coerceIn(0, (stations.size - 1).coerceAtLeast(0))
    val currentStation = stations.getOrNull(safeIndex)

    val isCurrentStationPlaying = currentStation != null &&
        currentTrack?.title == currentStation.name &&
        isPlaying

    if (compact) {
        if (currentStation == null) return
        val stripShape = RoundedCornerShape(16.dp)
        val stripBorderColor by animateColorAsState(
            targetValue = if (isCurrentStationPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.55f) else DarkRefTheme.HairlineBorder,
            animationSpec = tween(200),
            label = "CompactRadioBorder"
        )
        val (compactInteraction, compactScale) = rememberTactilePressScale(0.985f)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = compactScale
                    scaleY = compactScale
                }
                .clip(stripShape)
                .background(DarkRefTheme.SurfaceCard)
                .border(
                    width = 1.dp,
                    color = stripBorderColor,
                    shape = stripShape
                )
                .clickable(
                    interactionSource = compactInteraction,
                    indication = LocalIndication.current
                ) {
                    if (isCurrentStationPlaying) {
                        viewModel.pause()
                    } else {
                        playOnlineSafely { viewModel.playRadioStation(currentStation) }
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isCurrentStationPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.16f)
                        else DarkRefTheme.SurfaceCardElevated
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isCurrentStationPlaying) {
                    LiveEqualizerBars(
                        isPlaying = true,
                        color = DarkRefTheme.AccentAmber,
                        width = 16.dp,
                        height = 14.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Radio,
                        contentDescription = null,
                        tint = DarkRefTheme.AccentAmber,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isCurrentStationPlaying) DarkRefTheme.AccentAmber else DarkRefTheme.TextMuted)
                    )
                    Text(
                        text = currentStation.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Ефір ${safeIndex + 1}/${stations.size}  —  ${currentStation.genre ?: "Радіо"}",
                    fontSize = 11.5.sp,
                    color = DarkRefTheme.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable {
                        val newIdx = if (safeIndex > 0) safeIndex - 1 else stations.size - 1
                        onRadioIndexChange(newIdx)
                        val newStation = stations[newIdx]
                        if (isPlaying && currentTrack?.isLiveStream == true) {
                            playOnlineSafely { viewModel.playRadioStation(newStation) }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = DarkRefTheme.TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(DarkRefTheme.PrimaryCtaBg)
                    .clickable {
                        if (isCurrentStationPlaying) {
                            viewModel.pause()
                        } else if (currentTrack?.title == currentStation.name) {
                            playOnlineSafely { viewModel.play() }
                        } else {
                            playOnlineSafely { viewModel.playRadioStation(currentStation) }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isCurrentStationPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isCurrentStationPlaying) "Pause" else "Play",
                    tint = DarkRefTheme.PrimaryCtaFg,
                    modifier = Modifier.size(19.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable {
                        val newIdx = (safeIndex + 1) % stations.size
                        onRadioIndexChange(newIdx)
                        val newStation = stations[newIdx]
                        if (isPlaying && currentTrack?.isLiveStream == true) {
                            playOnlineSafely { viewModel.playRadioStation(newStation) }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = DarkRefTheme.TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        return
    }

    val haptic = LocalHapticFeedback.current
    val latestStations by rememberUpdatedState(stations)
    val latestOnRadioIndexChange by rememberUpdatedState(onRadioIndexChange)
    val latestPlayOnlineSafely by rememberUpdatedState(playOnlineSafely)
    val latestSafeIndex by rememberUpdatedState(safeIndex)

    fun switchToStation(newIdx: Int) {
        if (stations.isEmpty()) return
        val wrapped = ((newIdx % stations.size) + stations.size) % stations.size
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onRadioIndexChange(wrapped)
        val newStation = stations[wrapped]
        if (isPlaying && currentTrack?.isLiveStream == true) {
            playOnlineSafely { viewModel.playRadioStation(newStation) }
        }
    }

    fun toggleCurrentStation() {
        val station = currentStation ?: return
        if (isCurrentStationPlaying) {
            viewModel.pause()
        } else if (currentTrack?.title == station.name) {
            playOnlineSafely { viewModel.play() }
        } else {
            playOnlineSafely { viewModel.playRadioStation(station) }
        }
    }

    var isDraggingDial by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(stationIndexToFraction(safeIndex, stations.size)) }
    val targetNeedleFraction = if (isDraggingDial) {
        dragFraction
    } else {
        stationIndexToFraction(safeIndex, stations.size)
    }
    val smoothNeedleFraction by animateFloatAsState(
        targetValue = targetNeedleFraction,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "FmDialNeedle"
    )
    val activeNeedleFraction = if (isDraggingDial) dragFraction else smoothNeedleFraction
    val activeFmMhz = fractionToFmMhz(activeNeedleFraction)
    val activeFmDigits = String.format(Locale.US, "%.1f", activeFmMhz.coerceIn(FM_MIN_MHZ, FM_MAX_MHZ))
    val activeFmText = formatFmMhz(activeFmMhz)

    val spectrumRipple by if (isCurrentStationPlaying) {
        val infinite = rememberInfiniteTransition(label = "RadioSpectrum")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2f * kotlin.math.PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing)
            ),
            label = "RadioSpectrumPhase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val tunerShape = RoundedCornerShape(22.dp)
    val cardBorderColor by animateColorAsState(
        targetValue = when {
            isDraggingDial -> DarkRefTheme.AccentAmber.copy(alpha = 0.85f)
            isCurrentStationPlaying -> DarkRefTheme.AccentAmber.copy(alpha = 0.55f)
            else -> DarkRefTheme.HairlineBorder
        },
        animationSpec = tween(180),
        label = "RadioTunerBorder"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(tunerShape)
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    colors = listOf(
                        DarkRefTheme.SurfaceCardElevated,
                        DarkRefTheme.SurfaceCard
                    )
                )
            )
            .border(
                width = 1.dp,
                color = cardBorderColor,
                shape = tunerShape
            )
            .padding(16.dp)
    ) {
        // Top Telemetry Header + Station Name + Single Primary Play CTA
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = activeFmDigits,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = (-0.8).sp,
                        color = if (isDraggingDial || isCurrentStationPlaying) {
                            DarkRefTheme.AccentAmber
                        } else {
                            DarkRefTheme.TextPrimary
                        },
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "FM",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkRefTheme.AccentAmber
                        )
                        if (stations.isNotEmpty()) {
                            Text(
                                text = "${safeIndex + 1}/${stations.size}",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = DarkRefTheme.TextMuted,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isCurrentStationPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.16f)
                                else DarkRefTheme.SurfaceCardElevated
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isCurrentStationPlaying) {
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
                                    .background(DarkRefTheme.TextMuted)
                            )
                        }
                        Text(
                            text = stringResource(R.string.radio_live_badge),
                            fontSize = 10.sp,
                            color = if (isCurrentStationPlaying) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (currentStation != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    AnimatedContent(
                        targetState = currentStation,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(110)) },
                        label = "RadioStationHeader"
                    ) { station ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.clickable { toggleCurrentStation() }
                        ) {
                            Text(
                                text = station.name,
                                letterSpacing = (-0.25).sp,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = DarkRefTheme.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                text = station.genre ?: "Онлайн",
                                fontSize = 11.5.sp,
                                color = DarkRefTheme.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = station.codec ?: "MP3",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.AccentAmber,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(DarkRefTheme.AccentAmber.copy(alpha = 0.12f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            if (currentStation != null) {
                val (tunerPlayInteraction, tunerPlayScale) = rememberTactilePressScale(0.91f)
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = tunerPlayScale
                            scaleY = tunerPlayScale
                        }
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.PrimaryCtaBg)
                        .clickable(
                            interactionSource = tunerPlayInteraction,
                            indication = LocalIndication.current
                        ) { toggleCurrentStation() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isCurrentStationPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isCurrentStationPlaying) "Pause" else "Play",
                        tint = DarkRefTheme.PrimaryCtaFg,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // Interactive Spectrum Capsule FM Tuner Well
        if (stations.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            val dialWellShape = RoundedCornerShape(16.dp)
            val dialBorderColor by animateColorAsState(
                targetValue = if (isDraggingDial) DarkRefTheme.AccentAmber.copy(alpha = 0.78f)
                else DarkRefTheme.HairlineBorder,
                animationSpec = tween(160),
                label = "FmDialWellBorder"
            )
            val dialCd = stringResource(R.string.radio_title) + " FM dial " + activeFmText
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(dialWellShape)
                    .background(DarkRefTheme.BackgroundDark)
                    .border(1.dp, dialBorderColor, dialWellShape)
                    .semantics { contentDescription = dialCd }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .pointerInput(stations.size) {
                            detectTapGestures { offset ->
                                val currentStations = latestStations
                                if (currentStations.isEmpty()) return@detectTapGestures
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val tapFraction = (offset.x / w).coerceIn(0f, 1f)
                                val targetIdx = fractionToStationIndex(tapFraction, currentStations.size)
                                dragFraction = stationIndexToFraction(targetIdx, currentStations.size)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnRadioIndexChange(targetIdx)
                                latestPlayOnlineSafely { viewModel.playRadioStation(currentStations[targetIdx]) }
                            }
                        }
                        .pointerInput(stations.size) {
                            var lastSnappedIndex = -1
                            var dragStartIndex = -1
                            detectHorizontalDragGestures(
                                onDragStart = { startOffset ->
                                    val currentStations = latestStations
                                    if (currentStations.isEmpty()) return@detectHorizontalDragGestures
                                    dragStartIndex = latestSafeIndex
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    isDraggingDial = true
                                    val frac = (startOffset.x / w).coerceIn(0f, 1f)
                                    dragFraction = frac
                                    val idx = fractionToStationIndex(frac, currentStations.size)
                                    lastSnappedIndex = idx
                                    if (idx != latestSafeIndex) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnRadioIndexChange(idx)
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    val currentStations = latestStations
                                    if (currentStations.isEmpty()) return@detectHorizontalDragGestures
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val frac = (change.position.x / w).coerceIn(0f, 1f)
                                    dragFraction = frac
                                    val idx = fractionToStationIndex(frac, currentStations.size)
                                    if (idx != lastSnappedIndex) {
                                        lastSnappedIndex = idx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnRadioIndexChange(idx)
                                    }
                                },
                                onDragEnd = {
                                    val currentStations = latestStations
                                    if (currentStations.isEmpty()) {
                                        isDraggingDial = false
                                        return@detectHorizontalDragGestures
                                    }
                                    val finalIdx = fractionToStationIndex(dragFraction, currentStations.size)
                                    dragFraction = stationIndexToFraction(finalIdx, currentStations.size)
                                    isDraggingDial = false
                                    latestOnRadioIndexChange(finalIdx)
                                    latestPlayOnlineSafely { viewModel.playRadioStation(currentStations[finalIdx]) }
                                },
                                onDragCancel = {
                                    isDraggingDial = false
                                    val currentStations = latestStations
                                    if (dragStartIndex in currentStations.indices) {
                                        dragFraction = stationIndexToFraction(dragStartIndex, currentStations.size)
                                        latestOnRadioIndexChange(dragStartIndex)
                                    }
                                }
                            )
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val barCount = 36
                    val slotW = w / barCount
                    val barW = (slotW * 0.44f).coerceIn(2.5.dp.toPx(), 4.5.dp.toPx())
                    val centerBarY = h * 0.56f
                    val radius = barW / 2f

                    for (i in 0 until barCount) {
                        val frac = i.toFloat() / (barCount - 1).coerceAtLeast(1)
                        val dist = kotlin.math.abs(frac - activeNeedleFraction)
                        val bell = kotlin.math.exp(-(dist * dist) * 58f)
                        val ripple = if (isCurrentStationPlaying) {
                            0.12f * kotlin.math.sin(spectrumRipple + i * 0.55f)
                        } else {
                            0f
                        }
                        val harmonic = 0.08f * kotlin.math.sin(i * 0.9f + 0.4f)
                        val normHeight = (0.18f + 0.72f * bell + harmonic + ripple).coerceIn(0.14f, 0.98f)
                        val barH = (h * 0.82f) * normHeight
                        val x = frac * (w - barW)
                        val y = (centerBarY - barH / 2f).coerceIn(2.dp.toPx(), h - barH - 5.dp.toPx())

                        val barColor = when {
                            dist < 0.045f -> DarkRefTheme.PrimaryCtaBg
                            dist < 0.14f -> DarkRefTheme.AccentAmber
                            dist < 0.24f -> DarkRefTheme.AccentAmber.copy(alpha = 0.48f)
                            else -> DarkRefTheme.TextPrimary.copy(alpha = 0.16f)
                        }

                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x, y),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(radius, radius)
                        )
                    }

                    // Bottom detent dots for real stations
                    if (stations.size > 1) {
                        stations.indices.forEach { idx ->
                            val markerX = (w - barW) * stationIndexToFraction(idx, stations.size) + barW / 2f
                            val isSelectedMarker = idx == safeIndex
                            drawCircle(
                                color = if (isSelectedMarker) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary.copy(alpha = 0.32f),
                                radius = if (isSelectedMarker) 2.5.dp.toPx() else 1.4.dp.toPx(),
                                center = Offset(markerX, h - 2.dp.toPx())
                            )
                        }
                    }
                }

                // Tappable 3-station neighbor drum row directly under spectrum
                if (stations.size > 1) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val prevIdx = if (safeIndex > 0) safeIndex - 1 else stations.size - 1
                    val nextIdx = (safeIndex + 1) % stations.size
                    val prevStation = stations[prevIdx]
                    val nextStation = stations[nextIdx]
                    val prevFm = String.format(Locale.US, "%.1f", fractionToFmMhz(stationIndexToFraction(prevIdx, stations.size)))
                    val nextFm = String.format(Locale.US, "%.1f", fractionToFmMhz(stationIndexToFraction(nextIdx, stations.size)))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "‹ $prevFm ${prevStation.name}",
                            fontSize = 10.5.sp,
                            color = DarkRefTheme.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { switchToStation(prevIdx) }
                                .padding(vertical = 4.dp, horizontal = 2.dp)
                        )
                        Text(
                            text = "▲ $activeFmText",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = DarkRefTheme.AccentAmber,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                        Text(
                            text = "${nextStation.name} $nextFm ›",
                            fontSize = 10.5.sp,
                            color = DarkRefTheme.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { switchToStation(nextIdx) }
                                .padding(vertical = 4.dp, horizontal = 2.dp)
                        )
                    }
                }
            }
        }
    }
}
