package com.musicplayer.android.core.audio

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * Scans on-device audio files using Android MediaStore with robust error-handling
 * for permission revocations, OEM cursor idiosyncrasies, and audio clips filtering.
 * Also provides a real-time ContentObserver to automatically detect newly downloaded audio files.
 */
class LocalAudioScanner(private val context: Context) {

    /**
     * Observes Android MediaStore for file system changes (e.g. newly downloaded songs).
     * Emits whenever audio files are added, modified, or deleted on the device.
     */
    fun observeMediaChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                trySend(Unit)
            }
        }
        try {
            context.contentResolver.registerContentObserver(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
        awaitClose {
            try {
                context.contentResolver.unregisterContentObserver(observer)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    suspend fun getLocalAudioTracks(minDurationMs: Long = 20_000L): List<AudioTrack> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<AudioTrack>()
        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.Audio.Media.IS_PENDING)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projectionList.add(MediaStore.Audio.Media.IS_TRASHED)
        }
        val projection = projectionList.toTypedArray()

        // Broader selection to catch downloaded tracks that might not have IS_MUSIC set immediately,
        // while excluding 0-byte, half-downloaded (pending), and trashed files.
        val selectionBuilder = StringBuilder(
            "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.MIME_TYPE} LIKE 'audio/%') AND ${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.SIZE} > 0"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selectionBuilder.append(" AND ${MediaStore.Audio.Media.IS_PENDING} = 0")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            selectionBuilder.append(" AND ${MediaStore.Audio.Media.IS_TRASHED} = 0")
        }
        val selection = selectionBuilder.toString()
        val selectionArgs = arrayOf(minDurationMs.toString())
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val titleColumn = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val durationColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val albumIdColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
                val dataColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val nameColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val seenExactCopies = HashSet<String>()

                val artworkUriBase = Uri.parse("content://media/external/audio/albumart")

                while (cursor.moveToNext()) {
                    val filePath = if (dataColumn != -1) cursor.getString(dataColumn)?.lowercase().orEmpty() else ""
                    val displayName = if (nameColumn != -1) cursor.getString(nameColumn)?.lowercase().orEmpty() else ""
                    val checkString = filePath.ifBlank { displayName }

                    // Ignore voice messages from messengers, recorders, and system audio folders
                    if (isVoiceNoteOrSystemAudio(filePath, displayName)) {
                        continue
                    }

                    // Check valid audio extensions
                    val isAudioExtension = checkString.endsWith(".mp3") ||
                        checkString.endsWith(".m4a") ||
                        checkString.endsWith(".aac") ||
                        checkString.endsWith(".flac") ||
                        checkString.endsWith(".wav") ||
                        checkString.endsWith(".ogg") ||
                        checkString.endsWith(".opus") ||
                        checkString.endsWith(".webm") ||
                        checkString.isBlank() // If neither DATA nor DISPLAY_NAME is readable, pass through

                    if (!isAudioExtension) {
                        continue
                    }

                    val id = if (idColumn != -1) cursor.getLong(idColumn) else continue
                    if (UnplayableTrackRegistry.isUnplayable("local_$id")) {
                        continue
                    }
                    val title = if (titleColumn != -1) cursor.getString(titleColumn) ?: "Unknown" else "Unknown"
                    val artist = if (artistColumn != -1) cursor.getString(artistColumn) ?: "Unknown" else "Unknown"
                    val duration = if (durationColumn != -1) cursor.getLong(durationColumn) else 0L
                    val albumId = if (albumIdColumn != -1) cursor.getLong(albumIdColumn) else -1L
                    val fileSize = if (sizeColumn != -1) cursor.getLong(sizeColumn) else -1L

                    val exactKey = buildExactLocalCopyKey(title, duration, fileSize)
                    if (exactKey != null && !seenExactCopies.add(exactKey)) {
                        continue
                    }

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    )

                    val isReadable = try {
                        context.contentResolver.openAssetFileDescriptor(contentUri, "r")?.use { it.length != 0L } ?: false
                    } catch (_: Exception) {
                        false
                    }
                    if (!isReadable) {
                        continue
                    }

                    // Fix #9: Scoped storage compliant album art fallback (supports both album art URI and direct contentUri for ID3 extractor)
                    val albumArtUri = if (albumId > 0) {
                        ContentUris.withAppendedId(artworkUriBase, albumId)
                    } else null

                    // Android 10+ (Q+) uses contentUri for ContentResolver.loadThumbnail, while older APIs may have albumArtUri
                    val resolvedArtworkUrl = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        contentUri.toString()
                    } else {
                        albumArtUri?.toString() ?: contentUri.toString()
                    }

                    tracks.add(
                        AudioTrack(
                            id = "local_$id",
                            title = title,
                            artist = artist,
                            audioUrl = contentUri.toString(),
                            artworkUrl = resolvedArtworkUrl,
                            durationMs = duration,
                            isLocal = true,
                            isLiveStream = false
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Safely catch SecurityException or custom OEM database errors
            e.printStackTrace()
        }

        tracks
    }

    companion object {
        internal fun isVoiceNoteOrSystemAudio(filePath: String, displayName: String): Boolean {
            val path = filePath.replace('\\', '/').lowercase()
            val name = displayName.lowercase()

            val systemFolders = listOf(
                "/notifications/",
                "/ringtones/",
                "/alarms/",
                "/media/audio/ui/"
            )
            if (systemFolders.any { path.contains(it) }) return true

            val voiceFolders = listOf(
                "/whatsapp voice notes/",
                "/viber voice/",
                "/recordings/",
                "/call recordings/",
                "/sound_recorder/",
                "/soundrecorder/",
                "/voice recorder/",
                "/voicerecorder/"
            )
            if (voiceFolders.any { path.contains(it) }) return true

            if (path.contains("/telegram/telegram audio/") &&
                (name.startsWith("audio_") || name.endsWith(".ogg") || name.endsWith(".opus"))
            ) {
                return true
            }

            return name.startsWith("ptt-") ||
                name.startsWith("voice_") ||
                (name.startsWith("call_") && name.contains("record"))
        }

        internal fun buildExactLocalCopyKey(title: String, durationMs: Long, sizeBytes: Long): String? {
            val normalizedTitle = title.trim().lowercase()
            if (normalizedTitle.isBlank() || durationMs <= 0L || sizeBytes <= 0L) return null
            return "$normalizedTitle|$durationMs|$sizeBytes"
        }
    }
}
