package com.musicplayer.android.core.audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks online audio items that cannot be played (removed, private, geo-blocked,
 * live/upcoming streams, missing audio streams, or persistent playback errors)
 * so they are proactively hidden from search, trending, recommendations, and playlists.
 */
object UnplayableTrackRegistry {
    private const val PREFS_NAME = "music_player_unplayable_tracks"
    private const val ENTRY_TTL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_ENTRIES = 500

    private val UNAVAILABLE_TITLES = setOf(
        "[deleted video]",
        "[private video]",
        "[unavailable video]",
        "deleted video",
        "private video",
        "unavailable video"
    )

    private val entries = ConcurrentHashMap<String, Long>()
    private val _unplayableIds = MutableStateFlow<Set<String>>(emptySet())
    val unplayableIds: StateFlow<Set<String>> = _unplayableIds.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        try {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val expiredKeys = mutableListOf<String>()
            for ((k, v) in prefs.all) {
                val ts = (v as? Long) ?: continue
                if (now - ts in 0L until ENTRY_TTL_MS) {
                    entries[canonicalKey(k)] = ts
                } else {
                    expiredKeys.add(k)
                }
            }
            if (expiredKeys.isNotEmpty()) {
                val editor = prefs.edit()
                expiredKeys.forEach { editor.remove(it) }
                editor.apply()
            }
            publishSnapshot()
        } catch (_: Throwable) {
            // Non-fatal in unit tests or restricted storage environments
        }
    }

    fun canonicalKey(trackId: String): String = trackId.trim()

    fun isUnplayable(trackId: String?): Boolean {
        val key = trackId?.let { canonicalKey(it) }?.takeIf { it.isNotBlank() } ?: return false
        val now = System.currentTimeMillis()
        if (checkAndPruneEntry(key, now)) return true
        val altKey = when {
            key.startsWith("youtube_") -> key.removePrefix("youtube_")
            !key.contains("_") -> "youtube_$key"
            else -> null
        }
        return if (altKey != null && altKey.isNotBlank()) checkAndPruneEntry(altKey, now) else false
    }

    private fun checkAndPruneEntry(key: String, now: Long): Boolean {
        val ts = entries[key] ?: return false
        if (now - ts in 0L until ENTRY_TTL_MS) {
            return true
        }
        entries.remove(key)
        appContext?.let { ctx ->
            runCatching {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove(key).apply()
            }
        }
        publishSnapshot()
        return false
    }

    fun markUnplayable(trackId: String?, context: Context? = null) {
        val key = trackId?.let { canonicalKey(it) }?.takeIf { it.isNotBlank() } ?: return
        if (key.startsWith("local_") || key.startsWith("radio_")) return

        val now = System.currentTimeMillis()
        entries[key] = now

        val evictedKeys = mutableListOf<String>()
        if (entries.size > MAX_ENTRIES) {
            val overflow = entries.entries
                .sortedBy { it.value }
                .take(entries.size - MAX_ENTRIES)
            for (entry in overflow) {
                entries.remove(entry.key)
                evictedKeys.add(entry.key)
            }
        }

        publishSnapshot()

        val ctx = context?.applicationContext ?: appContext
        if (ctx != null) {
            runCatching {
                val editor = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                evictedKeys.forEach { editor.remove(it) }
                editor.putLong(key, now).apply()
            }
        }
    }

    fun clearIfPlayable(trackId: String?, context: Context? = null) {
        val key = trackId?.let { canonicalKey(it) }?.takeIf { it.isNotBlank() } ?: return
        val altKey = if (key.startsWith("youtube_")) key.removePrefix("youtube_") else null
        var removed = entries.remove(key) != null
        if (altKey != null && entries.remove(altKey) != null) {
            removed = true
        }
        if (removed) {
            publishSnapshot()
            val ctx = context?.applicationContext ?: appContext
            if (ctx != null) {
                runCatching {
                    val editor = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    editor.remove(key)
                    if (altKey != null) editor.remove(altKey)
                    editor.apply()
                }
            }
        }
    }

    fun clearAllForTests() {
        entries.clear()
        _unplayableIds.value = emptySet()
    }

    fun isUnavailablePlaceholderTitle(title: String?): Boolean {
        val normalized = title?.trim()?.lowercase().orEmpty()
        return normalized.isBlank() || normalized in UNAVAILABLE_TITLES
    }

    fun isPlayableStreamItem(item: StreamInfoItem): Boolean {
        val st = item.streamType
        if (st != StreamType.VIDEO_STREAM && st != StreamType.AUDIO_STREAM) return false
        if (item.duration <= 0L) return false
        if (isUnavailablePlaceholderTitle(item.name)) return false
        return true
    }

    fun isPermanentlyUnplayableException(e: Throwable): Boolean {
        return e is ContentNotAvailableException || e.cause is ContentNotAvailableException
    }

    fun isTrackDisplayable(track: AudioTrack): Boolean {
        if (track.id.isBlank()) return false
        if (isUnavailablePlaceholderTitle(track.title)) return false
        if (isUnplayable(track.id)) return false
        val hasResolvableSource = track.id.startsWith("youtube_") || track.id.startsWith("soundcloud_")
        if (!hasResolvableSource && track.audioUrl.isBlank()) return false
        return true
    }

    private fun publishSnapshot() {
        _unplayableIds.value = entries.keys.toSet()
    }
}
