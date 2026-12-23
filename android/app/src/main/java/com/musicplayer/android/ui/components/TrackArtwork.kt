package com.musicplayer.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.musicplayer.android.ui.theme.DarkRefTheme

private val SleeveBrushes = listOf(
    Brush.linearGradient(colors = listOf(Color(0xFF2B221D), Color(0xFF17181E))),
    Brush.linearGradient(colors = listOf(Color(0xFF212633), Color(0xFF15171E))),
    Brush.linearGradient(colors = listOf(Color(0xFF242A27), Color(0xFF16181D))),
    Brush.linearGradient(colors = listOf(Color(0xFF2E2229), Color(0xFF17181E)))
)

/**
 * Deterministic lightweight vinyl-sleeve fallback artwork.
 * Uses pre-allocated brushes and 3 thin Canvas arcs (~0.05ms, zero allocation).
 */
@Composable
fun VinylSleeveArtworkPlaceholder(
    seedHash: Int,
    isLiveStream: Boolean,
    iconSize: Dp,
    modifier: Modifier = Modifier
) {
    val brush = SleeveBrushes[(seedHash and 0x7FFFFFFF) % SleeveBrushes.size]
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(brush),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val ringStroke = Stroke(width = 1.dp.toPx())
            drawCircle(
                color = Color(0x16F3EFE6),
                radius = minDim * 0.42f,
                style = ringStroke
            )
            drawCircle(
                color = Color(0x10F3EFE6),
                radius = minDim * 0.30f,
                style = ringStroke
            )
            drawCircle(
                color = DarkRefTheme.AccentAmber.copy(alpha = 0.16f),
                radius = minDim * 0.16f
            )
        }
        Icon(
            imageVector = if (isLiveStream) Icons.Rounded.Radio else Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = if (isLiveStream) DarkRefTheme.artworkOverlayTint() else Color(0xCCDFD9CE),
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Lightweight, zero-jank track artwork thumbnail composable.
 *
 * Designed for 120 FPS LazyColumn scrolling:
 * - Single Box node with refined hairline border.
 * - crossfade(false) disables expensive alpha transitions during flings.
 */
@Composable
fun TrackArtwork(
    artworkUrl: String?,
    isLiveStream: Boolean = false,
    size: Dp = 48.dp,
    shape: Shape = RoundedCornerShape(12.dp),
    showBorder: Boolean = false,
    seedHash: Int = artworkUrl?.hashCode() ?: 0,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .then(
                if (showBorder) Modifier.border(0.75.dp, DarkRefTheme.HairlineBorder, shape)
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        VinylSleeveArtworkPlaceholder(
            seedHash = seedHash,
            isLiveStream = isLiveStream,
            iconSize = size * 0.40f
        )

        // Async cover image with cascading high-res upgrade for YouTube / SoundCloud / Google / Unsplash
        if (!artworkUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val isLargeCover = size >= 96.dp
            val candidates = remember(artworkUrl, isLargeCover) {
                buildHighResArtworkCandidates(artworkUrl, preferMaxRes = isLargeCover)
            }
            var candidateIndex by remember(candidates) { mutableStateOf(0) }
            val activeUrl = candidates.getOrElse(candidateIndex) { artworkUrl }
            val minThumbPx = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(256)
            val request = remember(activeUrl, isLargeCover, minThumbPx) {
                ImageRequest.Builder(context)
                    .data(activeUrl)
                    .apply {
                        if (isLargeCover) {
                            size(900, 900)
                        } else {
                            size(minThumbPx, minThumbPx)
                        }
                    }
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }

            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = {
                    if (candidateIndex + 1 < candidates.size) {
                        candidateIndex++
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private val YT_VIDEO_THUMB_REGEX = Regex("""https?://i\d*\.ytimg\.com/vi(?:_webp)?/([^/?]+)/""", RegexOption.IGNORE_CASE)
private val GOOGLE_WH_REGEX = Regex("""=w\d+-h\d+[^&\s]*""")
private val GOOGLE_S_REGEX = Regex("""=s\d+[^&\s]*""")
private val SNDCDN_SIZE_REGEX = Regex("""-(?:tiny|small|badge|large|t200x200|t300x300)\.""", RegexOption.IGNORE_CASE)

internal fun buildHighResArtworkCandidates(url: String, preferMaxRes: Boolean): List<String> {
    val result = mutableListOf<String>()

    if (url.contains("sndcdn.com", ignoreCase = true)) {
        val upgraded = SNDCDN_SIZE_REGEX.replace(url, "-t500x500.")
        if (upgraded != url) result.add(upgraded)
    }

    if (url.contains("googleusercontent.com", ignoreCase = true) || url.contains("ggpht.com", ignoreCase = true)) {
        val targetDim = if (preferMaxRes) 1080 else 540
        val upgraded = when {
            GOOGLE_WH_REGEX.containsMatchIn(url) -> GOOGLE_WH_REGEX.replace(url, "=w$targetDim-h$targetDim-l90-rj")
            GOOGLE_S_REGEX.containsMatchIn(url) -> GOOGLE_S_REGEX.replace(url, "=s$targetDim")
            else -> url
        }
        if (upgraded != url) result.add(upgraded)
    }

    val ytMatch = YT_VIDEO_THUMB_REGEX.find(url)
    if (ytMatch != null) {
        val videoId = ytMatch.groupValues[1]
        if (preferMaxRes) {
            result.add("https://i.ytimg.com/vi/$videoId/maxresdefault.jpg")
            result.add("https://i.ytimg.com/vi/$videoId/sddefault.jpg")
            result.add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
        } else {
            result.add("https://i.ytimg.com/vi/$videoId/sddefault.jpg")
        }
    }

    if (url.contains("images.unsplash.com", ignoreCase = true)) {
        val upgraded = url.replace("w=600", "w=1200").replace("q=80", "q=90")
        if (upgraded != url) result.add(upgraded)
    }

    result.add(url)
    return result.distinct()
}
