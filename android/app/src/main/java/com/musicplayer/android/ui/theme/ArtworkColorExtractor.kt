package com.musicplayer.android.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ArtworkPalette(
    val backgroundArgb: Int,
    val accentArgb: Int
)

/**
 * Zero-dependency full palette extractor using Coil + HSV scoring.
 * Derives a cohesive Apple-Music-style deep tinted background and vibrant accent from track artwork.
 */
object ArtworkColorExtractor {

    suspend fun extractPalette(context: Context, artworkUrl: String?): ArtworkPalette? {
        if (artworkUrl.isNullOrBlank()) return null
        return withContext(Dispatchers.Default) {
            try {
                val request = ImageRequest.Builder(context.applicationContext)
                    .data(artworkUrl)
                    .size(48)
                    .allowHardware(false)
                    .build()
                val result = Coil.imageLoader(context.applicationContext).execute(request)
                val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                    ?: return@withContext null
                extractPaletteFromBitmap(bitmap)
            } catch (_: Throwable) {
                null
            }
        }
    }

    internal fun extractPaletteFromBitmap(bitmap: Bitmap): ArtworkPalette? {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 2 || h <= 2 || bitmap.config == Bitmap.Config.ALPHA_8) return null

        val buckets = IntArray(36)
        val satSum = FloatArray(36)
        val valSum = FloatArray(36)
        val hsv = FloatArray(3)

        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)

        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                val alpha = (pixel ushr 24) and 0xFF
                if (alpha >= 200) {
                    android.graphics.Color.colorToHSV(pixel, hsv)
                    val s = hsv[1]
                    val v = hsv[2]
                    if (s >= 0.20f && v in 0.18f..0.96f) {
                        val bin = ((hsv[0] / 10f).toInt()).coerceIn(0, 35)
                        buckets[bin]++
                        satSum[bin] += s
                        valSum[bin] += v
                    }
                }
                x += stepX
            }
            y += stepY
        }

        var bestBin = -1
        var bestScore = 0f
        for (i in 0 until 36) {
            val count = buckets[i]
            if (count == 0) continue
            val avgSat = satSum[i] / count
            val score = count * (0.55f + avgSat)
            if (score > bestScore) {
                bestScore = score
                bestBin = i
            }
        }
        if (bestBin < 0) return null

        val count = buckets[bestBin].toFloat()
        val dominantHue = bestBin * 10f + 5f
        val avgSat = satSum[bestBin] / count
        val avgVal = valSum[bestBin] / count

        // Deep, rich studio-grade tinted background (always readable dark ink contrast)
        val bgSat = (avgSat * 0.65f).coerceIn(0.24f, 0.44f)
        val bgVal = (avgVal * 0.20f).coerceIn(0.08f, 0.14f)
        val bgArgb = android.graphics.Color.HSVToColor(floatArrayOf(dominantHue, bgSat, bgVal))

        // Cohesive vibrant accent on top of the tinted background
        val accentSat = avgSat.coerceIn(0.42f, 0.80f)
        val accentVal = avgVal.coerceIn(0.68f, 0.92f)
        val accentArgb = android.graphics.Color.HSVToColor(floatArrayOf(dominantHue, accentSat, accentVal))

        return ArtworkPalette(backgroundArgb = bgArgb, accentArgb = accentArgb)
    }
}
