package com.musicplayer.android.core.audio

import android.app.DownloadManager
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.musicplayer.android.core.database.CachedTrackEntity
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.network.ServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URI
import kotlin.coroutines.coroutineContext

/**
 * Downloads audio tracks directly into private application storage or device public storage
 * (Environment.DIRECTORY_MUSIC / ExternalFilesDir) with fast chunked range fetching
 * to avoid Google Video CDN playback rate throttling.
 *
 * Implements:
 * - Direct device downloading with clean "Artist - Title.mp3" naming
 * - Resolves all sources (YouTube, SoundCloud, Direct, Jamendo, Audius)
 * - Anti-throttle chunked Range requests for YouTube streams
 * - MediaScanner registration for immediate visibility in system music apps
 * - System DownloadManager enqueue fallback
 * - Content-Type validation and file size limits (50 KB min, 150 MB max)
 * - Cancellation support & .tmp cleanup
 */
object TrackDownloadManager {
    private const val TAG = "TrackDownloadManager"
    private const val OFFLINE_FOLDER = "offline_tracks"
    private const val OFFLINE_COVERS_FOLDER = "offline_covers"
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private val YT_THUMB_ID_REGEX = Regex("""https?://i\d*\.ytimg\.com/vi(?:_webp)?/([^/?]+)/""", RegexOption.IGNORE_CASE)
    const val MAX_FILE_SIZE_BYTES = 150L * 1024 * 1024 // 150 MB
    const val MIN_FILE_SIZE_BYTES = 50L * 1024 // 50 KB minimum for valid audio

    fun getOfflineCoversDirectory(context: Context): File {
        val dir = File(context.filesDir, OFFLINE_COVERS_FOLDER)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun findOfflineCoverFile(context: Context, trackId: String): File? {
        if (trackId.isBlank()) return null
        val safeName = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_") + ".jpg"
        val file = File(getOfflineCoversDirectory(context), safeName)
        return file.takeIf { it.exists() && it.length() > 500L }
    }

    fun getOfflineTracksDirectory(context: Context): File {
        val dir = File(context.filesDir, OFFLINE_FOLDER)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    /**
     * Resolves the best writable device directory for saving user music tracks.
     * Tries public Environment.DIRECTORY_MUSIC first, falls back to external app files dir.
     */
    fun getDeviceMusicDirectory(context: Context): File {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val publicDir = try {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            } catch (e: Exception) {
                null
            }

            if (publicDir != null && (publicDir.exists() || publicDir.mkdirs()) && publicDir.canWrite()) {
                return publicDir
            }
        }

        val extFilesDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        if (extFilesDir != null && (extFilesDir.exists() || extFilesDir.mkdirs())) {
            return extFilesDir
        }

        return getOfflineTracksDirectory(context)
    }

    /**
     * Cleans up orphaned .tmp files left over from cancelled or crashed downloads.
     */
    fun cleanupOrphanTempFiles(context: Context) {
        try {
            val privateDir = getOfflineTracksDirectory(context)
            privateDir.listFiles { _, name -> name.endsWith(".tmp") }?.forEach { it.delete() }

            val deviceDir = getDeviceMusicDirectory(context)
            if (deviceDir != privateDir) {
                deviceDir.listFiles { _, name -> name.endsWith(".tmp") }?.forEach { it.delete() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error cleaning up temp files", e)
        }
    }

    /**
     * Resolves the direct audio stream URL for any supported music source:
     * - YouTube: extracts video ID and calls YouTubeExtractorService
     * - SoundCloud: resolves via ServerConfig.resolveSoundCloudStreamUrl
     * - Jamendo: resolves via ServerConfig.resolveJamendoStreamUrl
     * - Audius / Direct: resolves via ServerConfig or returns raw audioUrl
     */
    suspend fun resolveDirectStreamUrl(
        track: AudioTrack,
        backendBaseUrl: String = ServerConfig.DEFAULT_BASE_URL
    ): String? = withContext(Dispatchers.IO) {
        when {
            track.id.startsWith("youtube_") || track.audioUrl.contains("youtube.com") || track.audioUrl.contains("youtu.be") -> {
                val videoId = if (track.id.startsWith("youtube_")) {
                    track.id.removePrefix("youtube_")
                } else {
                    try {
                        YouTubeExtractorService.extractVideoIdFromUri(Uri.parse(track.audioUrl))
                            ?: track.id.removePrefix("youtube_")
                    } catch (e: Exception) {
                        track.id.removePrefix("youtube_")
                    }
                }
                YouTubeExtractorService.resolveAudioStreamUrl(videoId)
            }
            track.id.startsWith("soundcloud_") -> {
                if (track.audioUrl.startsWith("soundcloud://")) {
                    ExternalPlaylistService.resolveSoundCloudAudioStreamUrlSync(track.audioUrl)
                        ?: run {
                            val fallbackQuery = "${track.artist} ${track.title}".trim()
                            val best = if (fallbackQuery.isNotBlank()) {
                                YouTubeExtractorService.search(fallbackQuery, limit = 1).firstOrNull()
                            } else null
                            best?.externalId?.let { YouTubeExtractorService.resolveAudioStreamUrl(it) }
                        }
                } else {
                    val externalId = track.id.removePrefix("soundcloud_")
                    ServerConfig.resolveSoundCloudStreamUrl(externalId, track.audioUrl, backendBaseUrl)
                }
            }
            track.id.startsWith("jamendo_") -> {
                val externalId = track.id.removePrefix("jamendo_")
                ServerConfig.resolveJamendoStreamUrl(externalId, track.audioUrl, backendBaseUrl)
            }
            track.id.startsWith("audius_") -> {
                val externalId = track.id.removePrefix("audius_")
                ServerConfig.resolveAudiusStreamUrl(externalId, backendBaseUrl)
            }
            else -> track.audioUrl
        }
    }

    /**
     * Downloads an audio track from ANY source directly onto the user's device storage
     * (e.g. /Music/Artist - Title.mp3), bypassing Google Video CDN throttle with chunked streaming,
     * registers with MediaScanner for system music apps, and returns the downloaded File.
     */
    suspend fun downloadTrackToDevice(
        context: Context,
        track: AudioTrack,
        backendBaseUrl: String = ServerConfig.DEFAULT_BASE_URL,
        onProgress: ((Int) -> Unit)? = null
    ): File? = withContext(Dispatchers.IO) {
        if (track.isLiveStream) {
            Log.w(TAG, "Refusing to download live stream: ${track.id}")
            return@withContext null
        }

        // Clean & sanitize file name
        val targetFileName = buildSafeTrackFileName(track.artist, track.title, track.id)

        val targetDir = getDeviceMusicDirectory(context)
        val targetFile = File(targetDir, targetFileName)
        val tempFile = File(targetDir, "$targetFileName.${System.nanoTime()}.tmp")

        if (targetFile.exists() && targetFile.length() >= MIN_FILE_SIZE_BYTES) {
            Log.d(TAG, "Track already exists on device: ${targetFile.absolutePath}")
            onProgress?.invoke(100)
            return@withContext targetFile
        }

        var directStreamUrl = resolveDirectStreamUrl(track, backendBaseUrl)
        if (directStreamUrl.isNullOrBlank()) {
            Log.w(TAG, "Initial stream URL resolve returned null for ${track.id}, retrying...")
            delay(800)
            directStreamUrl = resolveDirectStreamUrl(track, backendBaseUrl)
        }
        if (directStreamUrl.isNullOrBlank()) {
            Log.e(TAG, "Failed to resolve stream URL for track: ${track.id}")
            return@withContext null
        }

        val client = NetworkClient.getExternalOkHttpClient(context)
        val isYouTube = track.id.startsWith("youtube_") || directStreamUrl.contains("googlevideo.com")

        var input: InputStream? = null
        var output: FileOutputStream? = null

        try {
            // Check if chunked Range downloading is viable (for fast YouTube CDN download)
            var totalContentLength = -1L
            var supportsRange = false

            try {
                val headReq = Request.Builder()
                    .url(directStreamUrl)
                    .head()
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                    .build()
                val headResp = client.newCall(headReq).execute()
                if (headResp.isSuccessful) {
                    val clHeader = headResp.header("Content-Length")?.toLongOrNull()
                    if (clHeader != null && clHeader in (MIN_FILE_SIZE_BYTES..MAX_FILE_SIZE_BYTES)) {
                        totalContentLength = clHeader
                        supportsRange = headResp.header("Accept-Ranges")?.contains("bytes") == true || isYouTube
                    }
                }
                headResp.close()
            } catch (e: Exception) {
                Log.d(TAG, "HEAD request check skipped: ${e.message}")
            }

            output = FileOutputStream(tempFile)

            // Fast chunked mode for YouTube (1MB chunks bypasses rate limiting)
            if (isYouTube && supportsRange && totalContentLength > 0) {
                Log.d(TAG, "Downloading with anti-throttle Range chunks for $targetFileName (Total: $totalContentLength bytes)")
                val chunkSize = 1024 * 1024L // 1 MB
                var bytesDownloaded = 0L

                while (bytesDownloaded < totalContentLength && coroutineContext.isActive) {
                    val endByte = (bytesDownloaded + chunkSize - 1).coerceAtMost(totalContentLength - 1)
                    val rangeReq = Request.Builder()
                        .url(directStreamUrl)
                        .header("Range", "bytes=$bytesDownloaded-$endByte")
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                        .build()

                    val chunkBytes = client.newCall(rangeReq).execute().use { resp ->
                        if (!resp.isSuccessful && resp.code != 206) {
                            throw IllegalStateException("Range request failed with HTTP ${resp.code}")
                        }
                        val stream = resp.body?.byteStream() ?: throw IllegalStateException("Empty chunk stream")
                        val buffer = ByteArray(32768)
                        var read: Int
                        var readInChunk = 0L
                        stream.use { s ->
                            while (s.read(buffer).also { read = it } != -1) {
                                if (!coroutineContext.isActive) {
                                    tempFile.delete()
                                    return@withContext null
                                }
                                output?.write(buffer, 0, read)
                                bytesDownloaded += read
                                readInChunk += read
                            }
                        }
                        readInChunk
                    }

                    if (chunkBytes == 0L) {
                        throw IllegalStateException("Empty range chunk")
                    }

                    val progress = ((bytesDownloaded * 100) / totalContentLength).toInt().coerceIn(0, 100)
                    onProgress?.invoke(progress)
                }

                if (!coroutineContext.isActive || bytesDownloaded < totalContentLength) {
                    output.close()
                    output = null
                    tempFile.delete()
                    return@withContext null
                }
            } else {
                // High-performance streaming mode with large 64KB buffers
                Log.d(TAG, "Downloading with streaming mode for $targetFileName")
                val request = Request.Builder()
                    .url(directStreamUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "*/*")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.e(TAG, "Download failed for ${track.id}: HTTP ${response.code}")
                        output?.close()
                        output = null
                        tempFile.delete()
                        return@withContext null
                    }

                    val body = response.body ?: run {
                        output?.close()
                        output = null
                        tempFile.delete()
                        return@withContext null
                    }
                    val cl = body.contentLength().takeIf { it > 0 } ?: totalContentLength
                    if (cl > MAX_FILE_SIZE_BYTES) {
                        Log.e(TAG, "File exceeds max size limit ($cl > $MAX_FILE_SIZE_BYTES): ${track.id}")
                        output?.close()
                        output = null
                        tempFile.delete()
                        return@withContext null
                    }

                    input = body.byteStream()
                    val buffer = ByteArray(65536) // 64 KB buffer
                    var totalBytes = 0L
                    var bytesRead: Int

                    while (input!!.read(buffer).also { bytesRead = it } != -1) {
                        if (!coroutineContext.isActive) {
                            tempFile.delete()
                            return@withContext null
                        }
                        output?.write(buffer, 0, bytesRead)
                        totalBytes += bytesRead
                        if (totalBytes > MAX_FILE_SIZE_BYTES) {
                            Log.e(TAG, "Downloaded stream exceeded max size limit: ${track.id}")
                            output?.close()
                            output = null
                            tempFile.delete()
                            return@withContext null
                        }

                        if (cl > 0 && onProgress != null) {
                            val progress = ((totalBytes * 100) / cl).toInt().coerceIn(0, 100)
                            onProgress(progress)
                        }
                    }
                }
            }

            output?.flush()
            output?.close()
            output = null
            input?.close()
            input = null

            if (!coroutineContext.isActive) {
                tempFile.delete()
                return@withContext null
            }

            if (tempFile.length() < MIN_FILE_SIZE_BYTES) {
                Log.e(TAG, "Downloaded file too small: ${tempFile.length()} bytes")
                tempFile.delete()
                return@withContext null
            }

            if (tempFile.renameTo(targetFile)) {
                Log.i(TAG, "Successfully downloaded track to device: ${targetFile.absolutePath} (${targetFile.length()} bytes)")

                // Download cover art and embed ID3v2.3 metadata/cover into real MP3 files BEFORE MediaStore export
                val localCoverUri = downloadArtworkToOfflineCache(context, track.id, track.artworkUrl)
                val coverBytes = localCoverUri?.let { resolveLocalFileFromUriString(it) }
                    ?.takeIf { it.exists() && it.length() > 500L }
                    ?.let { file -> runCatching { file.readBytes() }.getOrNull() }
                embedId3MetadataAndCoverIfMp3(
                    audioFile = targetFile,
                    title = track.title,
                    artist = track.artist,
                    jpegBytes = coverBytes
                )

                onProgress?.invoke(100)

                // Register with Android MediaStore (or export to public Music on Android 10+)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exportToPublicMediaStore(context, targetFile, track)
                } else {
                    try {
                        MediaScannerConnection.scanFile(
                            context,
                            arrayOf(targetFile.absolutePath),
                            arrayOf("audio/mpeg", "audio/mp4", "audio/*")
                        ) { path, uri ->
                            Log.d(TAG, "Indexed by Android MediaScanner: $path -> $uri")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "MediaScanner notification failed: ${e.message}")
                    }
                }

                targetFile
            } else {
                Log.e(TAG, "Failed to rename temp file to ${targetFile.name}")
                tempFile.delete()
                null
            }
        } catch (e: CancellationException) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading track ${track.id} to device: ${e.message}", e)
            if (tempFile.exists()) tempFile.delete()
            null
        } finally {
            try { input?.close() } catch (ignored: Exception) {}
            try { output?.close() } catch (ignored: Exception) {}
        }
    }

    internal fun detectAudioContainer(file: File): Pair<String, String> {
        if (!file.exists() || file.length() < 12L) return "audio/mpeg" to ".mp3"
        val header = ByteArray(12)
        val readCount = try {
            file.inputStream().use { it.read(header) }
        } catch (_: Exception) {
            return "audio/mpeg" to ".mp3"
        }
        if (readCount < 8) return "audio/mpeg" to ".mp3"
        return when {
            header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte() -> "audio/mp4" to ".m4a"
            (header[0].toInt() and 0xFF) == 0x1A &&
                (header[1].toInt() and 0xFF) == 0x45 &&
                (header[2].toInt() and 0xFF) == 0xDF &&
                (header[3].toInt() and 0xFF) == 0xA3 -> "audio/webm" to ".webm"
            header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte() -> "audio/ogg" to ".ogg"
            header[0] == 'f'.code.toByte() &&
                header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() &&
                header[3] == 'C'.code.toByte() -> "audio/flac" to ".flac"
            header[0] == 'R'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == 'F'.code.toByte() -> "audio/wav" to ".wav"
            else -> "audio/mpeg" to ".mp3"
        }
    }

    /**
     * Copies a downloaded audio file into public MediaStore Music/ on Android 10+
     * so it is visible in the system Files app and third-party music players.
     */
    private fun exportToPublicMediaStore(context: Context, file: File, track: AudioTrack) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver
        val (mimeType, _) = detectAudioContainer(file)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Audio.Media.TITLE, track.title.ifBlank { file.nameWithoutExtension })
            put(MediaStore.Audio.Media.ARTIST, track.artist.ifBlank { "Unknown" })
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            if (track.durationMs > 0L) {
                put(MediaStore.Audio.Media.DURATION, track.durationMs)
            }
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        var insertedUri: Uri? = null
        try {
            insertedUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(insertedUri)?.use { out ->
                file.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 65536)
                }
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(insertedUri, values, null, null)
            Log.i(TAG, "Exported track to public MediaStore Music/: $insertedUri")
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore export failed: ${e.message}")
            insertedUri?.let {
                try { resolver.delete(it, null, null) } catch (_: Exception) {}
            }
        }
    }

    /**
     * Enqueues a download via system Android DownloadManager (with system notification progress).
     */
    fun enqueueSystemDownload(
        context: Context,
        track: AudioTrack,
        resolvedUrl: String
    ): Long {
        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val safeArtist = track.artist.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        val safeTitle = track.title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        val fileName = "$safeArtist - $safeTitle.mp3"

        val request = DownloadManager.Request(Uri.parse(resolvedUrl))
            .setTitle(track.title)
            .setDescription(track.artist)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MUSIC, fileName)
            .addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")

        return downloadManager.enqueue(request)
    }

    suspend fun downloadTrackToPrivateStorage(
        context: Context,
        trackId: String,
        audioUrl: String,
        isLiveStream: Boolean = false,
        onProgress: ((Int) -> Unit)? = null
    ): File? = withContext(Dispatchers.IO) {
        if (isLiveStream) {
            Log.w(TAG, "Refusing to download live stream: $trackId")
            return@withContext null
        }

        val dir = getOfflineTracksDirectory(context)
        val safeFileName = "${trackId.replace("[^a-zA-Z0-9_-]".toRegex(), "_")}.mp3"
        val targetFile = File(dir, safeFileName)
        val tempFile = File(dir, "$safeFileName.${System.nanoTime()}.tmp")

        if (targetFile.exists() && targetFile.length() >= MIN_FILE_SIZE_BYTES) {
            return@withContext targetFile
        }

        val videoId = YouTubeExtractorService.extractVideoIdFromUrl(audioUrl)
            ?: trackId.takeIf { it.startsWith("youtube_") }?.removePrefix("youtube_")
        val effectiveDownloadUrl = if (!videoId.isNullOrBlank()) {
            YouTubeExtractorService.resolveAudioStreamUrlSync(videoId) ?: return@withContext null
        } else {
            audioUrl
        }

        val client = NetworkClient.getExternalOkHttpClient(context)
        val request = Request.Builder()
            .url(effectiveDownloadUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            .get()
            .build()

        var input: InputStream? = null
        var output: FileOutputStream? = null

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "Download failed for $audioUrl: HTTP ${response.code}")
                    return@withContext null
                }

                val body = response.body
                if (body == null) {
                    Log.e(TAG, "Empty body received for $audioUrl")
                    return@withContext null
                }

                val contentLength = body.contentLength()
                if (contentLength > MAX_FILE_SIZE_BYTES) {
                    Log.e(TAG, "File exceeds max size limit (${contentLength} > $MAX_FILE_SIZE_BYTES): $audioUrl")
                    return@withContext null
                }

                input = body.byteStream()
                output = FileOutputStream(tempFile)

                val buffer = ByteArray(32768)
                var totalBytes: Long = 0
                var bytesRead: Int

                while (input!!.read(buffer).also { bytesRead = it } != -1) {
                    if (!coroutineContext.isActive) {
                        if (tempFile.exists()) tempFile.delete()
                        return@withContext null
                    }

                    output!!.write(buffer, 0, bytesRead)
                    totalBytes += bytesRead

                    if (totalBytes > MAX_FILE_SIZE_BYTES) {
                        if (tempFile.exists()) tempFile.delete()
                        return@withContext null
                    }

                    if (contentLength > 0 && onProgress != null) {
                        val progress = ((totalBytes * 100) / contentLength).toInt().coerceIn(0, 100)
                        onProgress(progress)
                    }
                }
            }

            output?.flush()
            output?.close()
            output = null
            input?.close()
            input = null

            if (tempFile.length() < MIN_FILE_SIZE_BYTES) {
                tempFile.delete()
                return@withContext null
            }

            if (tempFile.renameTo(targetFile)) {
                targetFile
            } else {
                if (tempFile.exists()) tempFile.delete()
                null
            }
        } catch (e: CancellationException) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Exception downloading track $trackId: ${e.message}", e)
            if (tempFile.exists()) tempFile.delete()
            null
        } finally {
            try { input?.close() } catch (ignored: Exception) {}
            try { output?.close() } catch (ignored: Exception) {}
        }
    }

    sealed interface UriDeleteOutcome {
        object Deleted : UriDeleteOutcome
        data class NeedsConsent(val uri: Uri, val recoverableIntentSender: IntentSender? = null) : UriDeleteOutcome
        object Failed : UriDeleteOutcome
    }

    /**
     * Builds the canonical `.mp3` file name used both when downloading to device storage
     * and when matching exported MediaStore entries back to [CachedTrackEntity].
     */
    fun buildSafeTrackFileName(artist: String, title: String, fallbackId: String): String {
        val safeArtist = artist.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        val base = when {
            safeArtist.isNotBlank() && safeTitle.isNotBlank() -> "$safeArtist - $safeTitle"
            safeTitle.isNotBlank() -> safeTitle
            safeArtist.isNotBlank() -> safeArtist
            else -> fallbackId.replace(Regex("""[^a-zA-Z0-9_-]"""), "_")
        }
        return "$base.mp3"
    }

    /**
     * Returns true when a downloaded [CachedTrackEntity] corresponds to an on-device [AudioTrack]
     * (either directly by track ID or by matching exported filename / artist + title).
     */
    private fun isUnknownArtistLabel(artist: String): Boolean {
        val norm = artist.trim().lowercase()
        return norm.isBlank() || norm == "<unknown>" || norm == "unknown" || norm == "unknown artist"
    }

    fun doesCachedEntityMatchLocalTrack(entity: CachedTrackEntity, track: AudioTrack): Boolean {
        if (!entity.hasValidDownloadedFile()) return false
        if (areTrackIdsEqual(entity.id, track.id)) return true

        val entityTitle = entity.title.trim()
        val trackTitle = track.title.trim()
        val entityArtist = entity.artist.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "").trim()
        val trackArtist = track.artist.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "").trim()
        val durationsCompatible = entity.durationMs <= 0L ||
            track.durationMs <= 0L ||
            kotlin.math.abs(entity.durationMs - track.durationMs) <= 2_500L

        val entityFileName = entity.localFilePath?.let { File(it).name } ?: ""
        val localSafeFileName = buildSafeTrackFileName(track.artist, track.title, track.id)
        val entityBaseName = File(entityFileName).nameWithoutExtension
        val localSafeBaseName = File(localSafeFileName).nameWithoutExtension
        if (entityBaseName.isNotBlank() && durationsCompatible) {
            if (entityBaseName.equals(localSafeBaseName, ignoreCase = true)) {
                return true
            }
            if (trackTitle.equals(entityBaseName, ignoreCase = true)) {
                return true
            }
        }

        if (entityTitle.isNotBlank() &&
            entityTitle.equals(trackTitle, ignoreCase = true) &&
            entityArtist.equals(trackArtist, ignoreCase = true) &&
            durationsCompatible
        ) {
            return true
        }

        return entityTitle.isNotBlank() &&
            entityTitle.equals(trackTitle, ignoreCase = true) &&
            isUnknownArtistLabel(trackArtist) &&
            entity.durationMs > 0L &&
            track.durationMs > 0L &&
            kotlin.math.abs(entity.durationMs - track.durationMs) <= 2_500L
    }

    /**
     * Finds public MediaStore audio URIs corresponding to an app-downloaded [CachedTrackEntity].
     */
    fun findPublicMediaStoreUrisForEntity(context: Context, entity: CachedTrackEntity): List<Uri> {
        val resolver = context.contentResolver
        val expectedFileName = entity.localFilePath?.let { File(it).name }
            ?: buildSafeTrackFileName(entity.artist, entity.title, entity.id)
        val uris = mutableListOf<Uri>()
        try {
            val baseNamePattern = "${File(expectedFileName).nameWithoutExtension}.%"
            val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME)
            resolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.DISPLAY_NAME} = ? OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?",
                arrayOf(expectedFileName, baseNamePattern),
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                while (cursor.moveToNext()) {
                    if (idIdx >= 0) {
                        uris.add(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idIdx)))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error querying MediaStore URIs for $expectedFileName: ${e.message}")
        }
        return uris
    }

    /**
     * Attempts to delete a MediaStore content URI across Android API 26-34.
     * On API 29-34 when permission is owned by another app, returns [UriDeleteOutcome.NeedsConsent].
     */
    fun tryDeleteMediaUri(context: Context, uri: Uri): UriDeleteOutcome {
        val resolver = context.contentResolver
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                try {
                    resolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)?.use { cursor ->
                        val dataIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                        if (cursor.moveToFirst() && dataIdx >= 0) {
                            val filePath = cursor.getString(dataIdx)
                            if (!filePath.isNullOrBlank()) {
                                val file = File(filePath)
                                if (file.exists()) file.delete()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Pre-Q physical file delete check failed: ${e.message}")
                }
            }
            val rowsDeleted = resolver.delete(uri, null, null)
            if (rowsDeleted > 0) UriDeleteOutcome.Deleted else UriDeleteOutcome.Failed
        } catch (securityException: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                securityException is RecoverableSecurityException
            ) {
                UriDeleteOutcome.NeedsConsent(
                    uri = uri,
                    recoverableIntentSender = securityException.userAction.actionIntent.intentSender
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                UriDeleteOutcome.NeedsConsent(uri = uri, recoverableIntentSender = null)
            } else {
                Log.w(TAG, "SecurityException deleting $uri: ${securityException.message}")
                UriDeleteOutcome.Failed
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed deleting MediaStore URI $uri: ${e.message}", e)
            UriDeleteOutcome.Failed
        }
    }

    /**
     * Enriches a scanned MediaStore track with the matched downloaded [CachedTrackEntity]'s artwork
     * so offline/YouTube covers are not overwritten by empty MediaStore content:// URIs.
     */
    fun enrichLocalTrackWithCachedArtwork(
        local: AudioTrack,
        cachedEntities: List<CachedTrackEntity>
    ): Pair<AudioTrack, Boolean> {
        val matched = cachedEntities.firstOrNull { doesCachedEntityMatchLocalTrack(it, local) }
            ?: return local to false
        val cachedArtwork = matched.artworkUrl?.takeIf { it.isNotBlank() }
        if (cachedArtwork != null) {
            val isMissingFileUri = cachedArtwork.startsWith("file://") &&
                (resolveLocalFileFromUriString(cachedArtwork)?.let { !it.exists() || it.length() <= 500L } == true)
            if (!isMissingFileUri) {
                return local.copy(artworkUrl = cachedArtwork) to true
            }
        }
        return local to true
    }

    internal fun resolveLocalFileFromUriString(uriStr: String): File? {
        return try {
            when {
                uriStr.startsWith("file://") -> {
                    val parsedPath = try {
                        URI(uriStr).path
                    } catch (_: Exception) {
                        uriStr.removePrefix("file://")
                    }
                    parsedPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                }
                uriStr.startsWith("/") -> File(uriStr)
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Embeds ID3v2.3 UTF-16LE TIT2, TPE1, and optional JPEG APIC cover art ONLY into real MP3 files.
     * Safely skips M4A (ftyp), WebM/MKV, OGG, FLAC, and WAV containers without altering them.
     */
    internal fun embedId3MetadataAndCoverIfMp3(
        audioFile: File,
        title: String,
        artist: String,
        jpegBytes: ByteArray?
    ): Boolean {
        if (!audioFile.exists() || audioFile.length() < 12L) return false
        val header = ByteArray(12)
        val readCount = try {
            audioFile.inputStream().use { it.read(header) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading audio header for ID3 check: ${e.message}")
            return false
        }
        if (readCount < 12) return false

        // Reject known non-MP3 container headers
        val isM4a = header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        val isWebm = (header[0].toInt() and 0xFF) == 0x1A &&
            (header[1].toInt() and 0xFF) == 0x45 &&
            (header[2].toInt() and 0xFF) == 0xDF &&
            (header[3].toInt() and 0xFF) == 0xA3
        val isOgg = header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
        val isFlac = header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
        val isRiff = header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte()
        if (isM4a || isWebm || isOgg || isFlac || isRiff) return false

        val hasId3 = header[0] == 'I'.code.toByte() &&
            header[1] == 'D'.code.toByte() &&
            header[2] == '3'.code.toByte()
        val hasMpegSync = (header[0].toInt() and 0xFF) == 0xFF &&
            (header[1].toInt() and 0xE0) == 0xE0
        if (!hasId3 && !hasMpegSync) return false

        val audioOffset = if (hasId3) {
            val tagBodySize = ((header[6].toInt() and 0x7F) shl 21) or
                ((header[7].toInt() and 0x7F) shl 14) or
                ((header[8].toInt() and 0x7F) shl 7) or
                (header[9].toInt() and 0x7F)
            val hasFooter = (header[5].toInt() and 0x10) != 0
            val totalTagSize = 10L + tagBodySize.toLong() + (if (hasFooter) 10L else 0L)
            if (totalTagSize >= audioFile.length()) return false
            totalTagSize
        } else {
            0L
        }

        val framesStream = ByteArrayOutputStream()
        if (title.isNotBlank()) {
            writeId3TextFrame(framesStream, "TIT2", title.trim())
        }
        if (artist.isNotBlank()) {
            writeId3TextFrame(framesStream, "TPE1", artist.trim())
        }
        if (jpegBytes != null && jpegBytes.size > 500) {
            writeId3ApicFrame(framesStream, jpegBytes)
        }
        val framesBytes = framesStream.toByteArray()
        if (framesBytes.isEmpty()) return false

        val id3Header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            0x03, 0x00, // ID3v2.3
            0x00,       // flags
            ((framesBytes.size ushr 21) and 0x7F).toByte(),
            ((framesBytes.size ushr 14) and 0x7F).toByte(),
            ((framesBytes.size ushr 7) and 0x7F).toByte(),
            (framesBytes.size and 0x7F).toByte()
        )

        val tmpFile = File(audioFile.parentFile ?: return false, "${audioFile.name}.id3tmp")
        return try {
            FileOutputStream(tmpFile).use { out ->
                out.write(id3Header)
                out.write(framesBytes)
                audioFile.inputStream().use { input ->
                    var skipped = 0L
                    while (skipped < audioOffset) {
                        val s = input.skip(audioOffset - skipped)
                        if (s <= 0L) {
                            if (input.read() == -1) break
                            skipped++
                        } else {
                            skipped += s
                        }
                    }
                    val buf = ByteArray(65536)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                    }
                }
                out.flush()
            }
            if (tmpFile.length() <= id3Header.size + framesBytes.size) {
                tmpFile.delete()
                return false
            }
            val replaced = if (tmpFile.renameTo(audioFile)) {
                true
            } else {
                val backup = File(audioFile.parentFile, "${audioFile.name}.id3bak")
                if (backup.exists()) backup.delete()
                if (audioFile.renameTo(backup)) {
                    if (tmpFile.renameTo(audioFile)) {
                        backup.delete()
                        true
                    } else {
                        backup.renameTo(audioFile)
                        tmpFile.delete()
                        false
                    }
                } else {
                    tmpFile.delete()
                    false
                }
            }
            replaced
        } catch (e: Exception) {
            Log.w(TAG, "Failed embedding ID3v2.3 metadata into ${audioFile.name}: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            false
        }
    }

    private fun writeId3TextFrame(out: ByteArrayOutputStream, frameId: String, text: String) {
        val textBytes = text.toByteArray(Charsets.UTF_16LE)
        val payloadSize = 1 + 2 + textBytes.size
        out.write(frameId.toByteArray(Charsets.ISO_8859_1), 0, 4)
        writeBigEndianInt(out, payloadSize)
        out.write(0)
        out.write(0)
        out.write(0x01) // UTF-16 with BOM
        out.write(0xFF) // BOM LE
        out.write(0xFE)
        out.write(textBytes)
    }

    private fun writeId3ApicFrame(out: ByteArrayOutputStream, jpegBytes: ByteArray) {
        val mimeBytes = "image/jpeg".toByteArray(Charsets.ISO_8859_1)
        // encoding(1) + mime + null(1) + pictureType(1) + emptyDescNull(1) + imageBytes
        val payloadSize = 1 + mimeBytes.size + 1 + 1 + 1 + jpegBytes.size
        out.write("APIC".toByteArray(Charsets.ISO_8859_1), 0, 4)
        writeBigEndianInt(out, payloadSize)
        out.write(0)
        out.write(0)
        out.write(0x00) // ISO-8859-1
        out.write(mimeBytes)
        out.write(0x00) // MIME terminator
        out.write(0x03) // Cover (front)
        out.write(0x00) // Empty description terminator
        out.write(jpegBytes)
    }

    private fun writeBigEndianInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    internal fun buildArtworkDownloadCandidates(trackId: String, artworkUrl: String?): List<String> {
        val candidates = mutableListOf<String>()
        val cleanUrl = artworkUrl?.trim().orEmpty()
        if (cleanUrl.isNotBlank()) {
            candidates.add(cleanUrl)
            val ytMatch = YT_THUMB_ID_REGEX.find(cleanUrl)
            if (ytMatch != null) {
                val vid = ytMatch.groupValues[1]
                candidates.add("https://i.ytimg.com/vi/$vid/sddefault.jpg")
                candidates.add("https://i.ytimg.com/vi/$vid/hqdefault.jpg")
            }
        }
        if (trackId.startsWith("youtube_")) {
            val vid = trackId.removePrefix("youtube_").trim()
            if (vid.isNotBlank()) {
                candidates.add("https://i.ytimg.com/vi/$vid/sddefault.jpg")
                candidates.add("https://i.ytimg.com/vi/$vid/hqdefault.jpg")
            }
        }
        return candidates.distinct()
    }

    internal fun ensureJpegBytes(rawBytes: ByteArray): ByteArray {
        if (rawBytes.size >= 3 &&
            (rawBytes[0].toInt() and 0xFF) == 0xFF &&
            (rawBytes[1].toInt() and 0xFF) == 0xD8 &&
            (rawBytes[2].toInt() and 0xFF) == 0xFF
        ) {
            return rawBytes
        }
        var bitmap: Bitmap? = null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            var inSample = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxDim > 1024) {
                while ((maxDim / inSample) > 1024) {
                    inSample *= 2
                }
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return rawBytes
            val out = ByteArrayOutputStream()
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)) {
                out.toByteArray()
            } else {
                rawBytes
            }
        } catch (_: Throwable) {
            rawBytes
        } finally {
            bitmap?.recycle()
        }
    }

    suspend fun downloadArtworkToOfflineCache(
        context: Context,
        trackId: String,
        artworkUrl: String?
    ): String? {
        if (!artworkUrl.isNullOrBlank()) {
            if (artworkUrl.startsWith("content://")) return artworkUrl
            if (artworkUrl.startsWith("file://")) {
                val existing = resolveLocalFileFromUriString(artworkUrl)
                if (existing != null && existing.exists() && existing.length() > 500L) {
                    return artworkUrl
                }
            }
        }
        val candidates = buildArtworkDownloadCandidates(trackId, artworkUrl)
            .filter { it.startsWith("http://") || it.startsWith("https://") }
        return withContext(Dispatchers.IO) {
            try {
                val existingCover = findOfflineCoverFile(context, trackId)
                if (existingCover != null) {
                    return@withContext Uri.fromFile(existingCover).toString()
                }
                if (candidates.isEmpty()) return@withContext null

                val coversDir = getOfflineCoversDirectory(context)
                val safeName = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_") + ".jpg"
                val targetFile = File(coversDir, safeName)
                val tmpFile = File(coversDir, "$safeName.${System.nanoTime()}.tmp")

                val client = NetworkClient.getExternalOkHttpClient(context)

                for (candidate in candidates) {
                    try {
                        val req = Request.Builder()
                            .url(candidate)
                            .header("User-Agent", USER_AGENT)
                            .get()
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val bytes = resp.body?.bytes() ?: return@use
                            if (bytes.size <= 500) return@use
                            val jpegBytes = ensureJpegBytes(bytes)
                            FileOutputStream(tmpFile).use { it.write(jpegBytes) }
                            if (tmpFile.exists() && tmpFile.length() > 500L) {
                                if (!tmpFile.renameTo(targetFile)) {
                                    if (targetFile.exists()) targetFile.delete()
                                    tmpFile.renameTo(targetFile)
                                }
                            }
                        }
                        if (targetFile.exists() && targetFile.length() > 500L) {
                            return@withContext Uri.fromFile(targetFile).toString()
                        }
                    } catch (e: CancellationException) {
                        if (tmpFile.exists()) tmpFile.delete()
                        throw e
                    } catch (e: Exception) {
                        if (tmpFile.exists()) tmpFile.delete()
                        Log.d(TAG, "Cover candidate failed for $trackId ($candidate): ${e.message}")
                    }
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to download offline cover for $trackId: ${e.message}")
                null
            }
        }
    }

    fun deleteDownloadedTrack(localFilePath: String?): Boolean {
        if (localFilePath.isNullOrBlank()) return false
        return try {
            val file = File(localFilePath)
            if (file.exists()) {
                val deleted = file.delete()
                Log.d(TAG, "Deleted offline track file: $localFilePath, success = $deleted")
                deleted
            } else {
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting offline track file: $localFilePath", e)
            false
        }
    }
}
