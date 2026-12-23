package com.musicplayer.android.core.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.network.ServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Decodes local or streamed audio tracks on-device into a compact 100ms vocal-band envelope
 * using [MediaExtractor] + [MediaCodec] so [LyricsAlignmentEngine] can match and align lyrics
 * to what is actually sung in the audio.
 */
object AndroidAudioEnvelopeReader {

    private const val TAG = "AudioEnvelopeReader"
    private const val MAX_DOWNLOAD_BYTES = 8_500_000L
    private const val CHUNK_BYTES = 1_048_576L // 1 MB range chunks for fast fetch without CDN throttle
    private const val MAX_SCAN_DURATION_US = 360_000_000L // Cap decode at 6 min
    private const val EXTRACT_TIMEOUT_MS = 28_000L
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val envelopeCache = object : LruCache<String, FloatArray>(12) {}

    fun cleanupOrphanScanFiles(context: Context) {
        try {
            context.applicationContext.cacheDir
                .listFiles { _, name -> name.startsWith("lyr_scan_") && name.endsWith(".tmp") }
                ?.forEach { runCatching { it.delete() } }
        } catch (_: Throwable) {
            // Non-fatal
        }
    }

    /**
     * Returns the normalized 200ms vocal-band envelope for [track], or `null` if audio cannot be
     * decoded safely in time (e.g., live streams, FairPlay DRM, or transient offline error).
     */
    suspend fun readVocalEnvelope(
        context: Context,
        track: AudioTrack,
        backendBaseUrl: String = ServerConfig.DEFAULT_BASE_URL
    ): FloatArray? = withContext(Dispatchers.IO) {
        if (track.isLiveStream) return@withContext null

        val cacheKey = "${track.id}|${track.durationMs}"
        synchronized(envelopeCache) {
            envelopeCache.get(cacheKey)?.let { return@withContext it }
        }

        val envelope = withTimeoutOrNull(EXTRACT_TIMEOUT_MS) {
            extractInternal(context.applicationContext, track, backendBaseUrl)
        }?.takeIf { it.size >= 15 }

        if (envelope != null) {
            synchronized(envelopeCache) {
                envelopeCache.put(cacheKey, envelope)
            }
        }
        envelope
    }

    private suspend fun extractInternal(
        context: Context,
        track: AudioTrack,
        backendBaseUrl: String
    ): FloatArray? {
        // 1. Check direct local / offline files (zero network cost)
        resolveLocalOrOfflineFile(context, track)?.let { localFile ->
            decodeExtractorSource { extractor -> extractor.setDataSource(localFile.absolutePath) }
                ?.let { return it }
        }

        if (track.audioUrl.startsWith("content://")) {
            decodeExtractorSource { extractor ->
                extractor.setDataSource(context, Uri.parse(track.audioUrl), null)
            }?.let { return it }
        }

        // 2. Resolve playable network stream URL
        val resolvedUrl = resolvePlayableStreamUrl(track, backendBaseUrl) ?: return null
        coroutineContext.ensureActive()

        val client = NetworkClient.getExternalOkHttpClient(context)
        val tempFile = File(context.cacheDir, "lyr_scan_${track.id.hashCode()}_${System.nanoTime()}.tmp")
        return try {
            val ok = if (resolvedUrl.contains(".m3u8", ignoreCase = true)) {
                downloadHlsAudio(client, resolvedUrl, tempFile, track)
            } else {
                downloadProgressiveAudio(client, resolvedUrl, tempFile)
            }
            if (!ok || tempFile.length() < 4096L) return null
            coroutineContext.ensureActive()
            decodeExtractorSource { extractor -> extractor.setDataSource(tempFile.absolutePath) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.d(TAG, "Envelope read skipped for ${track.id}: ${e.message}")
            null
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private suspend fun resolveLocalOrOfflineFile(context: Context, track: AudioTrack): File? {
        val url = track.audioUrl.trim()
        if (url.startsWith("file://") || url.startsWith("/")) {
            val file = TrackDownloadManager.resolveLocalFileFromUriString(url)
            if (file != null && file.isFile && file.canRead() && file.length() > 4096L) return file
        }

        val safeName = "${track.id.replace("[^a-zA-Z0-9_-]".toRegex(), "_")}.mp3"
        val offlineFile = File(TrackDownloadManager.getOfflineTracksDirectory(context), safeName)
        if (offlineFile.isFile && offlineFile.canRead() && offlineFile.length() > 4096L) {
            return offlineFile
        }

        val cachedPath = runCatching {
            AppDatabase.getDatabase(context).cachedTrackDao().getTrackByIdDirect(track.id)?.localFilePath
        }.getOrNull()
        if (!cachedPath.isNullOrBlank()) {
            val file = File(cachedPath)
            if (file.isFile && file.canRead() && file.length() > 4096L) return file
        }
        return null
    }

    private suspend fun resolvePlayableStreamUrl(
        track: AudioTrack,
        backendBaseUrl: String
    ): String? {
        if (track.id.startsWith("youtube_") || track.audioUrl.contains("youtube.com") || track.audioUrl.contains("youtu.be")) {
            val videoId = if (track.id.startsWith("youtube_")) {
                track.id.removePrefix("youtube_")
            } else {
                YouTubeExtractorService.extractVideoIdFromUrl(track.audioUrl)
                    ?: track.id.removePrefix("youtube_")
            }
            return YouTubeExtractorService.getCachedStreamUrl(videoId)
                ?: YouTubeExtractorService.resolveAudioStreamUrl(videoId)
        }
        return TrackDownloadManager.resolveDirectStreamUrl(track, backendBaseUrl)
    }

    private suspend fun downloadHlsAudio(
        client: OkHttpClient,
        playlistUrl: String,
        outFile: File,
        track: AudioTrack
    ): Boolean {
        val playlistText = fetchText(client, playlistUrl) ?: return false
        if (playlistText.contains("skd://", ignoreCase = true) ||
            playlistText.contains("METHOD=SAMPLE-AES", ignoreCase = true)
        ) {
            // FairPlay DRM HLS cannot be decoded directly; MusicPlayerService falls back to YouTube.
            val fallbackQuery = "${track.artist} ${track.title}".trim()
            val ytId = if (fallbackQuery.isNotBlank()) {
                YouTubeExtractorService.search(fallbackQuery, limit = 1).firstOrNull()?.externalId
            } else null
            val ytUrl = ytId?.let { YouTubeExtractorService.resolveAudioStreamUrl(it) } ?: return false
            return downloadProgressiveAudio(client, ytUrl, outFile)
        }

        val baseHttpUrl = playlistUrl.toHttpUrlOrNull()
        val mapMatch = Regex("""#EXT-X-MAP:URI="([^"]+)"""").find(playlistText)
        val initUrl = mapMatch?.groupValues?.getOrNull(1)?.let { raw ->
            if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
                raw
            } else {
                baseHttpUrl?.resolve(raw)?.toString()
            }
        }
        val segmentUrls = playlistText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { entry ->
                if (entry.startsWith("http://", ignoreCase = true) || entry.startsWith("https://", ignoreCase = true)) {
                    entry
                } else {
                    baseHttpUrl?.resolve(entry)?.toString()
                }
            }
            .toList()
        if (segmentUrls.isEmpty()) return false

        FileOutputStream(outFile).use { fos ->
            var written = 0L
            val allUrls = buildList {
                if (!initUrl.isNullOrBlank()) add(initUrl)
                addAll(segmentUrls)
            }
            for (segUrl in allUrls) {
                coroutineContext.ensureActive()
                if (written >= MAX_DOWNLOAD_BYTES) break
                val req = Request.Builder()
                    .url(segUrl)
                    .header("User-Agent", BROWSER_UA)
                    .get()
                    .build()
                client.newCall(req).execute().use respUse@{ resp ->
                    if (!resp.isSuccessful) return@respUse
                    val bytes = resp.body?.bytes() ?: return@respUse
                    val toWrite = minOf(bytes.size.toLong(), MAX_DOWNLOAD_BYTES - written).toInt()
                    if (toWrite > 0) {
                        fos.write(bytes, 0, toWrite)
                        written += toWrite
                    }
                }
            }
            fos.flush()
            return written > 4096L
        }
    }

    private suspend fun downloadProgressiveAudio(
        client: OkHttpClient,
        url: String,
        outFile: File
    ): Boolean {
        val useRangeChunks = url.contains("googlevideo.com", ignoreCase = true)
        FileOutputStream(outFile).use { fos ->
            if (useRangeChunks) {
                var pos = 0L
                while (pos < MAX_DOWNLOAD_BYTES) {
                    coroutineContext.ensureActive()
                    val end = minOf(pos + CHUNK_BYTES - 1L, MAX_DOWNLOAD_BYTES - 1L)
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", BROWSER_UA)
                        .header("Range", "bytes=$pos-$end")
                        .get()
                        .build()
                    val stop = client.newCall(req).execute().use chunkResp@{ resp ->
                        if (resp.code == 416) return@chunkResp true
                        if (!resp.isSuccessful && resp.code != 206) {
                            return false
                        }
                        val body = resp.body ?: return false
                        val buf = ByteArray(65_536)
                        var chunkBytes = 0L
                        body.byteStream().use { ins ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = ins.read(buf)
                                if (n == -1) break
                                fos.write(buf, 0, n)
                                chunkBytes += n
                            }
                        }
                        pos += chunkBytes
                        // HTTP 200 returned full stream, or partial chunk smaller than requested = EOF
                        resp.code == 200 || chunkBytes < CHUNK_BYTES
                    }
                    if (stop) break
                }
                fos.flush()
                return outFile.length() > 4096L
            } else {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", BROWSER_UA)
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return false
                    val body = resp.body ?: return false
                    val buf = ByteArray(65_536)
                    var written = 0L
                    body.byteStream().use { ins ->
                        while (written < MAX_DOWNLOAD_BYTES) {
                            coroutineContext.ensureActive()
                            val n = ins.read(buf)
                            if (n == -1) break
                            val take = minOf(n.toLong(), MAX_DOWNLOAD_BYTES - written).toInt()
                            fos.write(buf, 0, take)
                            written += take
                        }
                    }
                }
                fos.flush()
                return outFile.length() > 4096L
            }
        }
    }

    private fun fetchText(client: OkHttpClient, url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .get()
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }

    private suspend fun decodeExtractorSource(
        configureExtractor: (MediaExtractor) -> Unit
    ): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            configureExtractor(extractor)
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || inputFormat == null) return null

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var channelCount = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var isFloatPcm = inputFormat.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                AudioFormat.ENCODING_PCM_FLOAT

            var accumulator = LyricsAlignmentEngine.StreamingEnvelopeAccumulator(
                sampleRate = sampleRate,
                stepMs = LyricsAlignmentEngine.FINE_STEP_MS
            )

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var eosIdleTries = 0
            var scratch = ByteArray(16_384)

            while (!outputDone) {
                coroutineContext.ensureActive()

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(0L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            val sampleTimeUs = extractor.sampleTime
                            if (sampleSize < 0 || sampleTimeUs > MAX_SCAN_DURATION_US) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(info, if (inputDone) 5_000L else 1_500L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (inputDone) {
                                eosIdleTries++
                                if (eosIdleTries >= 60) {
                                    outputDone = true
                                }
                            }
                            break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            val newRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            val newChannels = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                            val newFloat = outFmt.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                                AudioFormat.ENCODING_PCM_FLOAT
                            if (newRate != sampleRate) {
                                sampleRate = newRate
                                accumulator = LyricsAlignmentEngine.StreamingEnvelopeAccumulator(
                                    sampleRate = sampleRate,
                                    stepMs = LyricsAlignmentEngine.FINE_STEP_MS
                                )
                            }
                            channelCount = newChannels
                            isFloatPcm = newFloat
                        }
                        outIdx >= 0 -> {
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    if (scratch.size < info.size) {
                                        scratch = ByteArray(info.size)
                                    }
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    outBuf.get(scratch, 0, info.size)
                                    if (isFloatPcm) {
                                        feedFloatPcm(accumulator, scratch, info.size, channelCount)
                                    } else {
                                        accumulator.feedPcm16InterleavedLittleEndian(scratch, info.size, channelCount)
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                                break
                            }
                        }
                        else -> break
                    }
                }
            }

            accumulator.finish()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.d(TAG, "Decode failed: ${e.message}")
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun feedFloatPcm(
        acc: LyricsAlignmentEngine.StreamingEnvelopeAccumulator,
        bytes: ByteArray,
        length: Int,
        channelCount: Int
    ) {
        val ch = channelCount.coerceAtLeast(1)
        val frameBytes = ch * 4
        val bb = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        while (bb.remaining() >= frameBytes) {
            var sum = 0.0
            for (c in 0 until ch) {
                sum += bb.float.toDouble()
            }
            acc.feedSample(sum / ch)
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(defaultValue) else defaultValue
}
