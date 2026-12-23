package com.musicplayer.android.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin audio-to-lyrics alignment engine.
 *
 * Extracts a vocal-band (280-3400 Hz) log-compressed RMS envelope from mono 16-bit PCM audio
 * and compares it against candidate synchronized lyric timelines using Pearson correlation +
 * physical boundary & active-onset guards.
 *
 * Handles:
 * - Music-video intros (silence / SFX / dialogue before singing starts, e.g. +3s to +25s)
 * - Unmarked speed-up / slowed uploads (e.g. SoundCloud 0.91x-0.93x edits)
 * - Disambiguating multiple same-duration LRCLIB uploads with different vocal start offsets
 */
object LyricsAlignmentEngine {

    const val DEFAULT_STEP_MS = 200L
    const val FINE_STEP_MS = 100L
    const val DEFAULT_SAMPLE_RATE = 16_000

    data class AlignmentResult(
        val offsetMs: Long = 0L,
        val tempoScale: Double = 1.0,
        val zeroCorr: Double = 0.0,
        val bestCorr: Double = 0.0
    )

    data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private class BiquadState(private val c: BiquadCoeffs) {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun process(x: Double): Double {
            val y = c.b0 * x + c.b1 * x1 + c.b2 * x2 - c.a1 * y1 - c.a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }
    }

    internal fun butterworthHighpass(cutoffHz: Double, sampleRate: Int): BiquadCoeffs {
        val omega = 2.0 * PI * cutoffHz / sampleRate
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / sqrt(2.0)
        val a0 = 1.0 + alpha
        return BiquadCoeffs(
            b0 = ((1.0 + cs) * 0.5) / a0,
            b1 = (-(1.0 + cs)) / a0,
            b2 = ((1.0 + cs) * 0.5) / a0,
            a1 = (-2.0 * cs) / a0,
            a2 = (1.0 - alpha) / a0
        )
    }

    internal fun butterworthLowpass(cutoffHz: Double, sampleRate: Int): BiquadCoeffs {
        val omega = 2.0 * PI * cutoffHz / sampleRate
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / sqrt(2.0)
        val a0 = 1.0 + alpha
        return BiquadCoeffs(
            b0 = ((1.0 - cs) * 0.5) / a0,
            b1 = (1.0 - cs) / a0,
            b2 = ((1.0 - cs) * 0.5) / a0,
            a1 = (-2.0 * cs) / a0,
            a2 = (1.0 - alpha) / a0
        )
    }

    /**
     * Streaming accumulator that computes normalized vocal-band (280-3400 Hz) RMS bins
     * directly from decoded PCM-16 chunks without keeping the entire PCM buffer in RAM.
     */
    class StreamingEnvelopeAccumulator(
        val sampleRate: Int,
        val stepMs: Long = DEFAULT_STEP_MS
    ) {
        private val hop = if (sampleRate > 0 && stepMs > 0L) {
            ((sampleRate.toLong() * stepMs) / 1000L).toInt().coerceAtLeast(1)
        } else 1
        private val hp = if (sampleRate > 0) BiquadState(butterworthHighpass(280.0, sampleRate)) else null
        private val lp = if (sampleRate > 0) BiquadState(butterworthLowpass(min(3400.0, sampleRate * 0.45), sampleRate)) else null

        private var sumSq = 0.0
        private var countInBin = 0
        private var rmsBins = DoubleArray(1024)
        private var size = 0

        fun feedSample(normMonoSample: Double) {
            if (hp == null || lp == null) return
            val filtered = lp.process(hp.process(normMonoSample))
            sumSq += filtered * filtered
            countInBin++
            if (countInBin >= hop) {
                appendRms(sqrt(sumSq / hop))
                sumSq = 0.0
                countInBin = 0
            }
        }

        fun feedPcm16InterleavedLittleEndian(
            bytes: ByteArray,
            length: Int,
            channelCount: Int
        ) {
            val ch = channelCount.coerceAtLeast(1)
            val frameBytes = ch * 2
            var offset = 0
            while (offset + frameBytes <= length) {
                var monoSum = 0.0
                for (c in 0 until ch) {
                    val lo = bytes[offset + c * 2].toInt() and 0xFF
                    val hi = bytes[offset + c * 2 + 1].toInt()
                    val sample = (hi shl 8) or lo
                    monoSum += sample / 32768.0
                }
                feedSample(monoSum / ch)
                offset += frameBytes
            }
        }

        private fun appendRms(v: Double) {
            if (size >= rmsBins.size) {
                rmsBins = rmsBins.copyOf(rmsBins.size * 2)
            }
            rmsBins[size++] = v
        }

        fun finish(): FloatArray {
            if (size <= 0) return FloatArray(0)
            return normalizeRmsEnvelope(rmsBins.copyOf(size))
        }
    }

    /**
     * Computes a normalized log-compressed vocal-band (280-3400 Hz) RMS envelope in [0f, 1.2f]
     * at [stepMs] resolution from mono 16-bit PCM samples.
     */
    fun computeVocalEnvelopeFromPcm16(
        pcm16Mono: ShortArray,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        stepMs: Long = DEFAULT_STEP_MS
    ): FloatArray {
        if (pcm16Mono.isEmpty() || sampleRate <= 0 || stepMs <= 0L) return FloatArray(0)
        val acc = StreamingEnvelopeAccumulator(sampleRate, stepMs)
        for (sample in pcm16Mono) {
            acc.feedSample(sample / 32768.0)
        }
        return acc.finish()
    }

    /**
     * Converts raw vocal-band RMS bins to a log-compressed envelope that preserves quiet verses
     * relative to loud drum-heavy choruses.
     */
    internal fun normalizeRmsEnvelope(rms: DoubleArray): FloatArray {
        if (rms.isEmpty()) return FloatArray(0)
        val sorted = rms.copyOf().apply { sort() }
        val p15 = percentileSorted(sorted, 15.0)
        val p75 = percentileSorted(sorted, 75.0)
        val scale = max(p75 - p15, 1e-4)
        val denom = ln(1.0 + 12.0)

        return FloatArray(rms.size) { idx ->
            val snr = max(rms[idx] - p15, 0.0) / scale
            val compressed = ln(1.0 + 6.0 * snr) / denom
            compressed.coerceIn(0.0, 1.2).toFloat()
        }
    }

    private fun percentileSorted(sorted: DoubleArray, pct: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val pos = (pct / 100.0) * (sorted.size - 1)
        val lo = pos.toInt().coerceIn(0, sorted.lastIndex)
        val hi = (lo + 1).coerceIn(0, sorted.lastIndex)
        val frac = pos - lo
        return sorted[lo] * (1.0 - frac) + sorted[hi] * frac
    }

    /**
     * Aligns [lines] to the real track's vocal [envelope].
     */
    fun align(
        lines: List<LyricsLine>,
        envelope: FloatArray,
        actualDurationMs: Long,
        candidateDurationSec: Double? = null,
        isTempoModified: Boolean = false,
        stepMs: Long = DEFAULT_STEP_MS
    ): AlignmentResult {
        if (lines.isEmpty() || envelope.isEmpty() || stepMs <= 0L) return AlignmentResult()

        val segs = buildVocalSegments(lines)
        if (segs.isEmpty()) return AlignmentResult()

        val stepSec = stepMs / 1000.0
        val durSec = if (actualDurationMs > 0L) actualDurationMs / 1000.0 else envelope.size * stepSec
        val candDurSec = candidateDurationSec?.takeIf { it > 10.0 } ?: durSec
        val firstSec = segs.first().first
        val lastSec = segs.last().second

        var envMean = 0.0
        for (v in envelope) envMean += v
        envMean /= envelope.size
        val envCentered = DoubleArray(envelope.size) { envelope[it] - envMean }
        var envNormSq = 0.0
        for (v in envCentered) envNormSq += v * v
        val envNorm = sqrt(envNormSq) + 1e-6

        fun correlationFor(stretch: Double, offsetSec: Double): Double {
            if (firstSec * stretch + offsetSec < -1.0) return -1e9
            val zeroFitsEof = (lastSec * stretch <= durSec + 2.0)
            if (zeroFitsEof && (lastSec * stretch + offsetSec > durSec + 3.5)) return -1e9

            val n = envelope.size
            val mask = FloatArray(n)
            var activeBins = 0
            for ((st, en) in segs) {
                val i0 = round((st * stretch + offsetSec) / stepSec).toInt().coerceIn(0, n)
                val i1 = round((en * stretch + offsetSec) / stepSec).toInt().coerceIn(0, n)
                for (bin in i0 until i1) {
                    if (mask[bin] == 0f) {
                        mask[bin] = 1f
                        activeBins++
                    }
                }
            }
            if (activeBins <= 1 || activeBins >= n - 1) return -1e9

            val mMean = activeBins.toDouble() / n
            val zeroPart = -mMean
            val onePart = 1.0 - mMean
            var dot = 0.0
            var mNormSq = 0.0
            for (i in 0 until n) {
                val mc = if (mask[i] > 0f) onePart else zeroPart
                dot += envCentered[i] * mc
                mNormSq += mc * mc
            }
            return dot / (envNorm * (sqrt(mNormSq) + 1e-6))
        }

        val hasPreGap = BooleanArray(segs.size) { i ->
            i == 0 || (segs[i].first - segs[i - 1].second) >= 0.45
        }

        fun onsetContrastFor(stretch: Double, offsetSec: Double): Double {
            val winBins = max(2, round(0.45 / stepSec).toInt())
            val gapBins = max(0, round(0.05 / stepSec).toInt())
            var sum = 0.0
            var count = 0
            for (i in segs.indices) {
                if (!hasPreGap[i]) continue
                val startBin = round((segs[i].first * stretch + offsetSec) / stepSec).toInt()
                val preStart = startBin - gapBins - winBins
                val preEnd = startBin - gapBins
                val postStart = startBin
                val postEnd = startBin + winBins
                if (preStart < 0 || postEnd > envelope.size || preEnd <= preStart) continue

                var preSum = 0.0
                for (b in preStart until preEnd) preSum += envelope[b]
                var postSum = 0.0
                for (b in postStart until postEnd) postSum += envelope[b]
                sum += (postSum / (preEnd - preStart)) - (preSum / (postEnd - postStart))
                count++
            }
            return if (count >= 3) sum / count else 0.0
        }

        val durDiff = durSec - candDurSec
        val ratio = if (candDurSec > 10.0) durSec / candDurSec else 1.0

        var bestRxOff = 0.0
        var bestRxCorr = -1e9
        var zeroRxCorr = -1e9
        val checkRatio = ratio in 0.72..1.35 && (isTempoModified || abs(ratio - 1.0) > 0.03)
        if (checkRatio) {
            zeroRxCorr = correlationFor(ratio, 0.0)
            bestRxCorr = zeroRxCorr
            var off = -3.0
            while (off <= 3.001) {
                val c = correlationFor(ratio, off)
                if (c > bestRxCorr) {
                    bestRxCorr = c
                    bestRxOff = off
                }
                off += 0.5
            }
        }

        val sLo = maxOf(-firstSec, minOf(-4.5, durDiff - 6.0), -25.0)
        val rawSHi = minOf(25.0, maxOf(6.0, durDiff + 6.0, durSec - lastSec + 3.0))
        val sHi = if (rawSHi < sLo) sLo + 4.0 else rawSHi

        val zero1xCorr = correlationFor(1.0, 0.0)
        var best1xOff = 0.0
        var best1xCorr = zero1xCorr

        val startGrid = (kotlin.math.round(sLo * 2.0) / 2.0)
        val endGrid = (kotlin.math.round(sHi * 2.0) / 2.0) + 0.01
        var off = startGrid
        while (off <= endGrid) {
            val c = correlationFor(1.0, off)
            if (c > best1xCorr) {
                val rejectLargeWhenZeroStrong =
                    abs(off) > 6.0 && zero1xCorr >= 0.30 && abs(durDiff) <= 9.0 && (c - zero1xCorr) < 0.16
                val rejectLargeSameDurJump =
                    abs(off) > 5.0 && abs(durDiff) <= 2.5 && zero1xCorr >= 0.25 && (c - zero1xCorr) < 0.18
                if (!rejectLargeWhenZeroStrong && !rejectLargeSameDurJump) {
                    best1xCorr = c
                    best1xOff = off
                }
            }
            off += 0.5
        }

        // Skipped-vocal guard: if rawFirst..shiftedFirst already has active vocals, never jump over them.
        if (best1xOff > 3.0 && zero1xCorr >= 0.24) {
            val skipEndSec = min(firstSec + best1xOff - 0.6, firstSec + 14.0)
            val b0 = ((firstSec + 0.3) / stepSec).toInt().coerceIn(0, envelope.size)
            val b1 = (skipEndSec / stepSec).toInt().coerceIn(0, envelope.size)
            if (b1 > b0 + 3) {
                var sum = 0.0
                var activeCount = 0
                for (i in b0 until b1) {
                    val v = envelope[i]
                    sum += v
                    if (v >= 0.18f) activeCount++
                }
                val skippedMean = sum / (b1 - b0)
                val skippedActiveFrac = activeCount.toDouble() / (b1 - b0)
                if (skippedMean >= 0.22 && skippedActiveFrac >= 0.50) {
                    best1xOff = 0.0
                    best1xCorr = zero1xCorr
                    var localOff = -2.5
                    while (localOff <= 2.501) {
                        val c = correlationFor(1.0, localOff)
                        if (c > best1xCorr) {
                            best1xCorr = c
                            best1xOff = localOff
                        }
                        localOff += 0.5
                    }
                }
            }
        }

        val gain1x = best1xCorr - max(zero1xCorr, -0.5)
        val sameDur = abs(durDiff) <= 2.5

        val coarseScale: Double
        val coarseOffSec: Double
        val coarseCorr: Double

        when {
            isTempoModified && ratio in 0.72..1.35 -> {
                coarseScale = ratio
                if (bestRxCorr - zeroRxCorr >= 0.05) {
                    coarseOffSec = bestRxOff
                    coarseCorr = bestRxCorr
                } else {
                    coarseOffSec = 0.0
                    coarseCorr = zeroRxCorr
                }
            }
            bestRxCorr > best1xCorr + 0.03 && ratio < 0.96 && zeroRxCorr >= 0.22 -> {
                coarseScale = ratio
                if (bestRxCorr - zeroRxCorr >= 0.05) {
                    coarseOffSec = bestRxOff
                    coarseCorr = bestRxCorr
                } else {
                    coarseOffSec = 0.0
                    coarseCorr = zeroRxCorr
                }
            }
            else -> {
                coarseScale = 1.0
                val reqGain = if (sameDur || abs(best1xOff) > 6.0) 0.14 else 0.055
                val reqMinCorr = if (sameDur) 0.28 else 0.20
                if (abs(best1xOff) >= 1.0 && gain1x >= reqGain && best1xCorr >= reqMinCorr) {
                    coarseOffSec = best1xOff
                    coarseCorr = best1xCorr
                } else {
                    coarseOffSec = 0.0
                    coarseCorr = zero1xCorr
                }
            }
        }

        // Fine 100ms refinement around the coarse winner using both envelope correlation and vocal-onset edge contrast.
        var chosenOffSec = coarseOffSec
        var finalCorr = coarseCorr
        val hasCoarseShift = (coarseScale != 1.0 || abs(coarseOffSec) >= 1.0)
        val fineRadius = if (hasCoarseShift) 0.6 else 0.8
        val baseCorr = correlationFor(coarseScale, coarseOffSec)
        val baseOnset = onsetContrastFor(coarseScale, coarseOffSec)
        val baseCombined = baseCorr + 0.28 * baseOnset
        var bestCombined = baseCombined
        var bestFineOff = coarseOffSec
        var bestFineCorr = baseCorr
        var bestFineOnset = baseOnset

        var d = -fineRadius
        while (d <= fineRadius + 0.001) {
            val candOff = coarseOffSec + d
            val c = correlationFor(coarseScale, candOff)
            if (c > -1e6) {
                val onset = onsetContrastFor(coarseScale, candOff)
                val combined = c + 0.28 * onset
                if (combined > bestCombined && c >= baseCorr - 0.008) {
                    bestCombined = combined
                    bestFineOff = candOff
                    bestFineCorr = c
                    bestFineOnset = onset
                }
            }
            d += 0.1
        }

        if (hasCoarseShift) {
            if (bestCombined > baseCombined + 0.002) {
                chosenOffSec = bestFineOff
                finalCorr = bestFineCorr
            }
        } else if (abs(bestFineOff) >= 0.29 && baseCorr >= 0.20) {
            val corrGain = bestFineCorr - baseCorr
            val onsetGain = bestFineOnset - baseOnset
            if (bestFineCorr >= baseCorr + 0.020 &&
                (corrGain >= 0.030 || (corrGain >= 0.020 && onsetGain >= 0.055))
            ) {
                chosenOffSec = bestFineOff
                finalCorr = bestFineCorr
            }
        }

        val finalOffsetMs = (chosenOffSec * 1000.0).roundToLong()
        return AlignmentResult(
            offsetMs = finalOffsetMs,
            tempoScale = coarseScale,
            zeroCorr = if (zero1xCorr < -1e6) 0.0 else zero1xCorr,
            bestCorr = if (finalCorr < -1e6) 0.0 else finalCorr
        )
    }

    /**
     * Trims excessive trailing silence on plain line-synced lines using the track's vocal [envelope],
     * returning updated lines on the **original (pre-transform)** timeline so subsequent [LrcParser.transformLines]
     * scaling and user/auto offset adjustments keep exact phrase endings intact.
     */
    fun refineLineEndings(
        lines: List<LyricsLine>,
        envelope: FloatArray,
        tempoScale: Double = 1.0,
        offsetMs: Long = 0L,
        stepMs: Long = FINE_STEP_MS
    ): List<LyricsLine> {
        if (lines.isEmpty() || envelope.isEmpty() || stepMs <= 0L) return lines
        val safeScale = if (tempoScale.isFinite() && tempoScale in 0.25..4.0) tempoScale else 1.0
        val winBins = (500L / stepMs).toInt().coerceAtLeast(3)

        return lines.mapIndexed { idx, line ->
            val nextRawMs = lines.getOrNull(idx + 1)?.timestampMs
            val hasExplicitShortEnd = line.endTimestampMs != null &&
                (nextRawMs == null || line.endTimestampMs < nextRawMs - 200L)
            if (line.words.isNotEmpty() || hasExplicitShortEnd || line.text.isBlank()) {
                return@mapIndexed line
            }
            val stAudioMs = round(line.timestampMs * safeScale + offsetMs).toLong().coerceAtLeast(0L)
            val ntAudioMs = if (nextRawMs != null) {
                round(nextRawMs * safeScale + offsetMs).toLong()
            } else {
                stAudioMs + 6_500L
            }
            val gapAudioMs = ntAudioMs - stAudioMs
            if (gapAudioMs <= 2_400L) return@mapIndexed line

            val minVocalAudioMs = (LrcParser.estimateLineMinVocalMs(line.text) * safeScale).toLong()
                .coerceIn(1_000L, (gapAudioMs - 250L).coerceAtLeast(1_000L))
            if (minVocalAudioMs >= gapAudioMs - 250L) return@mapIndexed line

            val bSt = (stAudioMs / stepMs).toInt().coerceIn(0, envelope.size)
            val bPkEnd = ((stAudioMs + minVocalAudioMs + 800L) / stepMs).toInt().coerceIn(0, envelope.size)
            if (bPkEnd <= bSt) return@mapIndexed line

            var peak = 0f
            for (b in bSt until bPkEnd) {
                if (envelope[b] > peak) peak = envelope[b]
            }
            if (peak < 0.25f) return@mapIndexed line

            val silenceThresh = max(0.11f, peak * 0.19f)
            val resumedThresh = max(0.22f, peak * 0.36f)
            val bSearchStart = ((stAudioMs + minVocalAudioMs) / stepMs).toInt().coerceIn(0, envelope.size)
            val bSearchEnd = ((ntAudioMs - 180L) / stepMs).toInt().coerceIn(0, envelope.size)
            if (bSearchEnd - bSearchStart < winBins) return@mapIndexed line

            val bResumedCheckEnd = min(envelope.size, ((ntAudioMs - 380L) / stepMs).toInt())
            var consec = 0
            var audioEndMs: Long? = null
            var b = bSearchStart
            while (b < bSearchEnd) {
                if (envelope[b] <= silenceThresh) {
                    consec++
                    if (consec >= winBins) {
                        val silenceBin = b - winBins + 1
                        // Guard against mid-line caesuras where vocals resume later in the same line.
                        val resumedBins = if (bResumedCheckEnd > b + 1) {
                            var activeAfter = 0
                            for (k in (b + 1) until bResumedCheckEnd) {
                                if (envelope[k] >= resumedThresh) activeAfter++
                            }
                            activeAfter
                        } else 0
                        if (resumedBins >= max(2, (bResumedCheckEnd - b) / 3)) {
                            consec = 0
                        } else {
                            audioEndMs = min(ntAudioMs - 120L, silenceBin * stepMs + 260L)
                            break
                        }
                    }
                } else {
                    consec = 0
                }
                b++
            }

            val finalAudioEnd = audioEndMs ?: return@mapIndexed line
            if (finalAudioEnd >= ntAudioMs - 220L || finalAudioEnd <= stAudioMs + minVocalAudioMs - 150L) {
                return@mapIndexed line
            }
            val rawEndMs = round((finalAudioEnd - offsetMs) / safeScale).toLong()
                .coerceAtLeast(line.timestampMs + 500L)
                .let { mapped ->
                    if (nextRawMs != null) mapped.coerceAtMost(nextRawMs - 100L) else mapped
                }
            if (rawEndMs >= (nextRawMs ?: Long.MAX_VALUE) - 100L) {
                line
            } else {
                line.copy(endTimestampMs = rawEndMs)
            }
        }
    }

    /**
     * Scores how naturally [lines] match the vocal [envelope] WITHOUT aggressive shifting,
     * allowing ranking among multiple same-duration candidates (e.g. official MV vs lyric upload).
     */
    fun scoreCandidateMatch(
        lines: List<LyricsLine>,
        envelope: FloatArray,
        actualDurationMs: Long,
        candidateDurationSec: Double? = null,
        isTempoModified: Boolean = false,
        stepMs: Long = DEFAULT_STEP_MS
    ): Double {
        if (lines.isEmpty() || envelope.isEmpty()) return 0.0
        val res = align(lines, envelope, actualDurationMs, candidateDurationSec, isTempoModified, stepMs)
        val unshiftedStrength = res.zeroCorr
        val shiftPenalty = if (res.tempoScale == 1.0 && abs(res.offsetMs) > 6_000L) 0.15 else 0.0
        val durPenalty = if (!isTempoModified && candidateDurationSec != null && candidateDurationSec > 10.0 && actualDurationMs > 0L) {
            val durDiff = abs((actualDurationMs / 1000.0) - candidateDurationSec)
            if (durDiff > 4.0) (durDiff - 4.0).coerceAtMost(15.0) * 0.015 else 0.0
        } else 0.0
        return (unshiftedStrength * 0.65 + res.bestCorr * 0.35 - shiftPenalty - durPenalty)
    }

    private fun buildVocalSegments(lines: List<LyricsLine>): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>(lines.size)
        for (i in lines.indices) {
            val line = lines[i]
            if (line.text.isBlank()) continue
            val stMs = line.timestampMs
            val nextStart = if (i + 1 < lines.size) lines[i + 1].timestampMs else stMs + 4_000L
            val explicitEnd = line.endTimestampMs ?: Long.MAX_VALUE
            val enMs = minOf(nextStart, explicitEnd, stMs + 5_000L).coerceAtLeast(stMs + 500L)
            out.add((stMs / 1000.0) to (enMs / 1000.0))
        }
        return out
    }
}
