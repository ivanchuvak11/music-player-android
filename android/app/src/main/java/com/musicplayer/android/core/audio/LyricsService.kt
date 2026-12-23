package com.musicplayer.android.core.audio

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.Normalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

@Serializable
data class LrcLibTrackDto(
    val id: Long = 0L,
    val trackName: String = "",
    val artistName: String = "",
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val hasWordSync: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
    val lyricsfile: String? = null
)

@Serializable
private data class CachedCandidatePayload(
    val id: Long = 0L,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
    val lyricsFile: String? = null,
    val durationSec: Double? = null,
    val instrumental: Boolean = false,
    val sourceName: String = LyricsSource.LRCLIB_SYNCED.name
)

@Serializable
private data class CachedLyricsPayload(
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
    val lyricsFile: String? = null,
    val instrumental: Boolean = false,
    val sourceName: String = LyricsSource.LRCLIB_SYNCED.name,
    val notFound: Boolean = false,
    val cachedAtMs: Long = 0L,
    val candidateDurationSec: Double? = null,
    val isTempoModified: Boolean = false,
    val alternateCandidates: List<CachedCandidatePayload> = emptyList()
)

data class LyricsCandidate(
    val id: Long = 0L,
    val syncedLines: List<LyricsLine>,
    val plainLyrics: String? = null,
    val source: LyricsSource = LyricsSource.LRCLIB_SYNCED,
    val durationSec: Double? = null,
    val isInstrumental: Boolean = false
)

sealed interface LyricsFetchResult {
    data class Found(
        val syncedLines: List<LyricsLine>,
        val plainLyrics: String?,
        val source: LyricsSource,
        val isInstrumental: Boolean = false,
        val candidateDurationSec: Double? = null,
        val isTempoModified: Boolean = false,
        val alternateCandidates: List<LyricsCandidate> = emptyList()
    ) : LyricsFetchResult

    data object NotFound : LyricsFetchResult
    data class Error(val message: String) : LyricsFetchResult
}

/**
 * Resolves synchronized word/line lyrics and plain lyrics for any [AudioTrack]:
 * 1. Sibling local `.lrc` file next to local/downloaded audio files
 * 2. Persistent disk cache (`v4|`) for offline reuse
 * 3. `lrclib.net` (`/api/get` -> structured `/api/search` -> broad `/api/search`), preferring `lyricsfile` word-sync
 * 4. NetEase Cloud Music (`music.163.com`) supporting both `yrc` word-sync and `lrc` line-sync (upgrades plain LRCLIB matches too)
 * 5. `api.lyrics.ovh` plain lyrics fallback for obscure tracks
 */
class LyricsService(
    private val httpClient: OkHttpClient,
    private val cacheRootDir: File?,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val neteaseBaseUrl: String = NETEASE_BASE_URL,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val lyricsOvhBaseUrl: String? = DEFAULT_LYRICS_OVH_BASE_URL,
    private val context: Context? = null
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val lyricsCacheDir: File?
        get() = cacheRootDir?.let { File(it, "lyrics_cache").apply { mkdirs() } }

    suspend fun fetchLyrics(track: AudioTrack, forceRefresh: Boolean = false): LyricsFetchResult =
        withContext(Dispatchers.IO) {
            if (track.isLiveStream) {
                return@withContext LyricsFetchResult.NotFound
            }

            // 1. Sibling local .lrc file always takes highest priority
            findLocalLrcContent(track.audioUrl)?.let { localLrc ->
                val lines = LrcParser.parse(localLrc)
                if (lines.isNotEmpty() || localLrc.isNotBlank()) {
                    return@withContext LyricsFetchResult.Found(
                        syncedLines = lines,
                        plainLyrics = if (lines.isEmpty()) localLrc.trim() else null,
                        source = LyricsSource.LOCAL_LRC
                    )
                }
            }

            val cacheKey = buildCacheKey(track)

            // 2. Disk cache (skip when forceRefresh = true)
            if (!forceRefresh) {
                readFromCache(cacheKey)?.let { cached ->
                    return@withContext cached
                }
            }

            // 3. Query LRCLIB -> NetEase -> lyrics.ovh
            val normalized = normalizeQuery(track.title, track.artist)
            if (normalized.trackName.isBlank()) {
                return@withContext LyricsFetchResult.NotFound
            }

            var anySourceResponded = false
            var lastError: Exception? = null
            suspend fun <T> runStep(block: () -> T?): T? {
                kotlin.coroutines.coroutineContext.ensureActive()
                return try {
                    block().also { anySourceResponded = true }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    null
                }
            }

            try {
                var fromNetEase = false
                var fromLyricsOvh = false

                val exactDto = if (normalized.artistName.isNotBlank()) {
                    runStep { queryExact(normalized, track.durationMs) }
                } else null

                val lrcLibRanked: List<LrcLibTrackDto> = when {
                    exactDto == null -> {
                        val searchRanked = runStep { querySearchCandidates(normalized, track.durationMs) }.orEmpty()
                        if (searchRanked.isNotEmpty()) searchRanked
                        else runStep { queryBroadSearchCandidates(normalized, track.durationMs) }.orEmpty()
                    }
                    exactDto.hasSyncedOrWordLyrics() && track.durationMs > 0L -> {
                        val extraRanked = try {
                            querySearchCandidates(normalized, track.durationMs)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                        val merged = (listOf(exactDto) + extraRanked).distinctBy { it.id }
                        if (merged.size > 1) {
                            pickRankedCandidates(
                                candidates = merged,
                                query = normalized,
                                durationMs = track.durationMs,
                                relaxDurationForTempoEdit = normalized.isTempoModified,
                                maxDurationDiffOverride = 40.0,
                                prioritizeDtoId = exactDto.id,
                                limit = 5
                            ).ifEmpty { listOf(exactDto) }
                        } else {
                            listOf(exactDto)
                        }
                    }
                    else -> {
                        val searchRanked = if (!exactDto.hasSyncedOrWordLyrics()) {
                            try {
                                querySearchCandidates(normalized, track.durationMs)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                        val syncedFromSearch = searchRanked.filter { it.hasSyncedOrWordLyrics() }
                        if (syncedFromSearch.isNotEmpty()) syncedFromSearch else listOf(exactDto)
                    }
                }

                val lrcLibMatch = lrcLibRanked.firstOrNull()
                val lrcLibHasSync = lrcLibMatch != null && lrcLibMatch.hasSyncedOrWordLyrics()

                val resolved: LrcLibTrackDto? = if (lrcLibHasSync) {
                    lrcLibMatch
                } else {
                    val neMatch = runStep { queryNetEase(normalized, track.durationMs) }
                    when {
                        neMatch != null && neMatch.hasSyncedOrWordLyrics() -> {
                            fromNetEase = true
                            neMatch
                        }
                        lrcLibMatch != null -> lrcLibMatch
                        neMatch != null -> {
                            fromNetEase = true
                            neMatch
                        }
                        else -> if (normalized.artistName.isNotBlank() && !lyricsOvhBaseUrl.isNullOrBlank()) {
                            runStep { queryLyricsOvh(normalized) }?.also { fromLyricsOvh = true }
                        } else null
                    }
                }

                if (resolved == null) {
                    if (!anySourceResponded && lastError != null) {
                        return@withContext LyricsFetchResult.Error(
                            lastError?.message ?: "Помилка завантаження тексту пісні"
                        )
                    }
                    if (anySourceResponded && lastError == null && track.durationMs > 0L) {
                        writeToCache(
                            cacheKey,
                            CachedLyricsPayload(
                                notFound = true,
                                cachedAtMs = nowMs()
                            )
                        )
                    }
                    return@withContext LyricsFetchResult.NotFound
                }

                val wordLines = resolved.lyricsfile?.let(LrcParser::parse).orEmpty()
                val syncedLines = when {
                    wordLines.isNotEmpty() -> wordLines
                    else -> resolved.syncedLyrics?.let(LrcParser::parse).orEmpty()
                }
                val plain = resolved.plainLyrics?.trim()?.takeIf { it.isNotBlank() }

                if (!resolved.instrumental && syncedLines.isEmpty() && plain == null) {
                    return@withContext LyricsFetchResult.NotFound
                }

                val source = when {
                    fromLyricsOvh -> LyricsSource.LYRICS_OVH_PLAIN
                    fromNetEase && syncedLines.isNotEmpty() -> LyricsSource.NETEASE_SYNCED
                    fromNetEase -> LyricsSource.NETEASE_PLAIN
                    syncedLines.isNotEmpty() -> LyricsSource.LRCLIB_SYNCED
                    else -> LyricsSource.LRCLIB_PLAIN
                }

                val parsedAlternates = if (!fromNetEase && !fromLyricsOvh && syncedLines.isNotEmpty()) {
                    lrcLibRanked.take(5).mapNotNull { cand ->
                        val cWords = cand.lyricsfile?.let(LrcParser::parse).orEmpty()
                        val cSynced = if (cWords.isNotEmpty()) cWords else cand.syncedLyrics?.let(LrcParser::parse).orEmpty()
                        if (cSynced.isEmpty()) null
                        else LyricsCandidate(
                            id = cand.id,
                            syncedLines = cSynced,
                            plainLyrics = cand.plainLyrics?.trim()?.takeIf { it.isNotBlank() },
                            source = LyricsSource.LRCLIB_SYNCED,
                            durationSec = cand.duration,
                            isInstrumental = cand.instrumental
                        )
                    }
                } else emptyList()

                val cachedAlternates = if (!fromNetEase && !fromLyricsOvh && syncedLines.isNotEmpty()) {
                    lrcLibRanked.take(5).mapNotNull { cand ->
                        if (!cand.hasSyncedOrWordLyrics()) null
                        else CachedCandidatePayload(
                            id = cand.id,
                            syncedLyrics = cand.syncedLyrics,
                            plainLyrics = cand.plainLyrics?.trim()?.takeIf { it.isNotBlank() },
                            lyricsFile = if (cand.hasWordSyncLyrics()) cand.lyricsfile else null,
                            durationSec = cand.duration,
                            instrumental = cand.instrumental,
                            sourceName = LyricsSource.LRCLIB_SYNCED.name
                        )
                    }
                } else emptyList()

                writeToCache(
                    cacheKey,
                    CachedLyricsPayload(
                        syncedLyrics = resolved.syncedLyrics,
                        plainLyrics = plain,
                        lyricsFile = if (wordLines.isNotEmpty()) resolved.lyricsfile else null,
                        instrumental = resolved.instrumental,
                        sourceName = source.name,
                        notFound = false,
                        cachedAtMs = nowMs(),
                        candidateDurationSec = resolved.duration,
                        isTempoModified = normalized.isTempoModified,
                        alternateCandidates = cachedAlternates
                    )
                )

                LyricsFetchResult.Found(
                    syncedLines = syncedLines,
                    plainLyrics = plain,
                    source = source,
                    isInstrumental = resolved.instrumental,
                    candidateDurationSec = resolved.duration,
                    isTempoModified = normalized.isTempoModified,
                    alternateCandidates = parsedAlternates
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LyricsFetchResult.Error(e.message ?: "Помилка завантаження тексту пісні")
            }
        }

    suspend fun saveCustomLrc(track: AudioTrack, lrcContent: String): LyricsFetchResult =
        withContext(Dispatchers.IO) {
            val trimmed = lrcContent.trim()
            if (trimmed.isEmpty()) return@withContext LyricsFetchResult.NotFound

            val syncedLines = LrcParser.parse(trimmed)
            val source = if (syncedLines.isNotEmpty()) LyricsSource.LOCAL_LRC else LyricsSource.LRCLIB_PLAIN
            writeToCache(
                buildCacheKey(track),
                CachedLyricsPayload(
                    syncedLyrics = if (syncedLines.isNotEmpty()) trimmed else null,
                    plainLyrics = if (syncedLines.isEmpty()) trimmed else null,
                    instrumental = false,
                    sourceName = source.name
                )
            )
            LyricsFetchResult.Found(
                syncedLines = syncedLines,
                plainLyrics = if (syncedLines.isEmpty()) trimmed else null,
                source = source
            )
        }

    internal fun findLocalLrcContent(audioUrl: String): String? {
        val localPath = when {
            audioUrl.startsWith("file://", ignoreCase = true) ->
                runCatching { java.net.URI(audioUrl).path }.getOrNull()
                    ?: audioUrl.removePrefix("file://")
            audioUrl.startsWith("content://", ignoreCase = true) -> {
                val appCtx = context?.applicationContext ?: return null
                runCatching {
                    appCtx.contentResolver.query(
                        Uri.parse(audioUrl),
                        arrayOf(MediaStore.Audio.Media.DATA),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val dataIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                        if (cursor.moveToFirst() && dataIdx >= 0) cursor.getString(dataIdx) else null
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
            }
            audioUrl.contains("://") -> return null
            else -> audioUrl
        }

        val audioFile = File(localPath)
        val parent = audioFile.parentFile ?: return null
        if (!parent.exists()) return null

        val baseName = audioFile.nameWithoutExtension
        val candidates = listOf(
            File(parent, "$baseName.lrc"),
            File(parent, "$baseName.LRC")
        )
        return candidates.firstOrNull { it.isFile && it.canRead() }
            ?.readText(Charsets.UTF_8)
            ?.takeIf { it.isNotBlank() }
    }

    internal fun normalizeQuery(rawTitle: String, rawArtist: String): NormalizedLyricsQuery {
        val rawCombined = "$rawTitle $rawArtist"
        val isTempoModified = TEMPO_MODIFIED_REGEX.containsMatchIn(rawCombined)
        val isInstrumental = INST_VERSION_REGEX.containsMatchIn(rawTitle)
        val preferVideoVersion = VIDEO_VERSION_HINT_REGEX.containsMatchIn(rawTitle)
        val allowVersionModifiers = VERSION_MODIFIER_REGEX.containsMatchIn(rawCombined)

        var title = cleanInvisibleAndQuotes(rawTitle)
            .replace(CJK_BRACKET_TAG_REGEX, " ")
            .replace(PIPE_TRAILING_REGEX, "")
            .replace(VIDEO_TAG_REGEX, " ")
            .replace(BRACKET_TAG_REGEX, " ")
            .replace(TRAILING_VIDEO_SUFFIX_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        var artist = cleanInvisibleAndQuotes(rawArtist)
            .replace(TOPIC_SUFFIX_REGEX, "")
            .replace(VEVO_SUFFIX_REGEX, "")
            .replace(OFFICIAL_ARTIST_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        val isGenericArtist = isGenericArtistName(artist)

        val dashSplit = DASH_SPLIT_REGEX.split(title, limit = 2)
        if (dashSplit.size == 2 && dashSplit[0].isNotBlank() && dashSplit[1].isNotBlank()) {
            val left = dashSplit[0].trim()
            val right = dashSplit[1].trim()
            when {
                left.equals(artist, ignoreCase = true) -> {
                    title = right
                }
                VERSION_DASH_SUFFIX_REGEX.matches(right) -> {
                    title = left
                }
                (isGenericArtist || left.length <= 60) -> {
                    artist = left
                    title = right
                }
            }
        } else {
            val quoteMatch = CJK_QUOTE_SPLIT_REGEX.matchEntire(title)
            if (quoteMatch != null) {
                val prefix = quoteMatch.groupValues[1].trim()
                val inner = quoteMatch.groupValues[2].trim()
                if (inner.isNotBlank()) {
                    if (prefix.isNotBlank() && (isGenericArtist || prefix.equals(artist, ignoreCase = true)) && prefix.length <= 36) {
                        if (isGenericArtist) artist = prefix
                        title = inner
                    } else if (prefix.isBlank()) {
                        title = inner
                    }
                }
            }
        }

        if (isGenericArtistName(artist)) {
            val byMatch = TRAILING_BY_ARTIST_REGEX.find(title)
            if (byMatch != null) {
                val candTitle = title.substring(0, byMatch.range.first).trim()
                val candArtist = byMatch.groupValues[1].trim()
                if (candTitle.length >= 2 && candArtist.length in 2..36) {
                    title = candTitle
                    artist = candArtist
                }
            }
        }

        title = cleanTitleRemainder(title)
        artist = cleanArtistName(artist)

        val resolvedArtist = if (isGenericArtistName(artist)) "" else artist
        val primaryArtist = extractPrimaryArtist(resolvedArtist)
        val baseTrack = extractBaseTrackName(title)

        return NormalizedLyricsQuery(
            trackName = title,
            artistName = resolvedArtist,
            primaryArtistName = primaryArtist,
            baseTrackName = baseTrack,
            isTempoModified = isTempoModified,
            isInstrumentalQuery = isInstrumental,
            preferVideoVersion = preferVideoVersion,
            allowVersionModifiers = allowVersionModifiers
        )
    }

    private fun isGenericArtistName(artist: String): Boolean =
        artist.isBlank() ||
            artist.equals("Unknown Artist", ignoreCase = true) ||
            artist.equals("Unknown", ignoreCase = true) ||
            artist.equals("YouTube", ignoreCase = true) ||
            artist.equals("SoundCloud", ignoreCase = true) ||
            artist.equals("Various Artists", ignoreCase = true) ||
            artist.equals("Невідомий виконавець", ignoreCase = true)

    private fun cleanInvisibleAndQuotes(s: String): String = s
        .replace("\u200B", "")
        .replace("\uFEFF", "")
        .replace("\u00AD", "")
        .replace('’', '\'')
        .replace('‘', '\'')
        .replace('“', '"')
        .replace('”', '"')

    private fun cleanTitleRemainder(raw: String): String = raw
        .replace(PIPE_TRAILING_REGEX, "")
        .replace(VIDEO_TAG_REGEX, " ")
        .replace(BRACKET_TAG_REGEX, " ")
        .replace(FEAT_REGEX, " ")
        .replace(INLINE_FEAT_TRAILING_REGEX, "")
        .replace(TRAILING_VIDEO_SUFFIX_REGEX, "")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim(' ', '-', '–', '—', '|', '/', '"')

    private fun cleanArtistName(raw: String): String = raw
        .replace(CHANNEL_AND_PREFIX_REGEX, "")
        .replace(TOPIC_SUFFIX_REGEX, "")
        .replace(VEVO_SUFFIX_REGEX, "")
        .replace(OFFICIAL_ARTIST_REGEX, "")
        .replace(FEAT_REGEX, " ")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim(' ', '-', '–', '—', ',')

    private fun extractPrimaryArtist(artist: String): String {
        if (artist.isBlank()) return ""
        val first = MULTI_ARTIST_SPLIT_REGEX.split(artist, limit = 2).firstOrNull()?.trim().orEmpty()
        return if (first.length >= 2) first else artist
    }

    private fun extractBaseTrackName(cleanTitle: String): String {
        val stripped = cleanTitle
            .replace(EXTRA_PAREN_REGEX, " ")
            .replace(TRAILING_PAREN_BRACKET_REGEX, " ")
            .replace(COLON_SUBTITLE_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim(' ', '-', '–', '—', ':')
        return if (stripped.length >= 2 && stripped != cleanTitle) stripped else cleanTitle
    }

    private fun executeLrcLibGet(url: okhttp3.HttpUrl): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("LRCLIB HTTP ${response.code}")
            return response.body?.string()?.takeIf { it.isNotBlank() }
        }
    }

    private fun queryExact(query: NormalizedLyricsQuery, durationMs: Long): LrcLibTrackDto? {
        val artistVariants = listOf(query.artistName, query.primaryArtistName)
            .filter { it.isNotBlank() }
            .distinct()
        val trackVariants = listOf(query.trackName, query.baseTrackName)
            .filter { it.isNotBlank() }
            .distinct()

        for (artist in artistVariants) {
            for (track in trackVariants) {
                val urlBuilder = "$baseUrl/api/get".toHttpUrlOrNull()?.newBuilder() ?: continue
                urlBuilder.addQueryParameter("track_name", track)
                urlBuilder.addQueryParameter("artist_name", artist)
                if (durationMs > 0L && !query.isTempoModified) {
                    urlBuilder.addQueryParameter("duration", (durationMs / 1000L).toString())
                }

                val body = executeLrcLibGet(urlBuilder.build()) ?: continue
                val dto = json.decodeFromString<LrcLibTrackDto>(body)
                if (dto.hasUsableLyrics() &&
                    !dto.isPlaceholderInstrumentalLyrics() &&
                    (!dto.instrumental || query.isInstrumentalQuery)
                ) {
                    return dto
                }
            }
        }
        return null
    }

    private fun querySearchCandidates(query: NormalizedLyricsQuery, durationMs: Long): List<LrcLibTrackDto> {
        val pairs = buildList {
            if (query.artistName.isNotBlank()) {
                add(query.trackName to query.artistName)
                if (query.primaryArtistName.isNotBlank() && query.primaryArtistName != query.artistName) {
                    add(query.trackName to query.primaryArtistName)
                }
                if (query.baseTrackName != query.trackName) {
                    add(query.baseTrackName to (query.primaryArtistName.ifBlank { query.artistName }))
                }
            } else {
                add(query.trackName to null)
            }
        }.distinct()

        for ((track, artist) in pairs) {
            val urlBuilder = "$baseUrl/api/search".toHttpUrlOrNull()?.newBuilder() ?: continue
            if (artist != null) {
                urlBuilder.addQueryParameter("track_name", track)
                urlBuilder.addQueryParameter("artist_name", artist)
            } else {
                urlBuilder.addQueryParameter("q", track)
            }

            val body = executeLrcLibGet(urlBuilder.build()) ?: continue
            val candidates = json.decodeFromString<List<LrcLibTrackDto>>(body)
                .filter { it.hasUsableLyrics() }
            val ranked = pickRankedCandidates(candidates, query, durationMs)
            if (ranked.isNotEmpty()) return ranked
            if (query.isTempoModified) {
                val tempoRelaxed = pickRankedCandidates(
                    candidates, query, durationMs,
                    relaxDurationForTempoEdit = true
                )
                if (tempoRelaxed.isNotEmpty()) return tempoRelaxed
            } else {
                val relaxedExtended = pickRankedCandidates(
                    candidates, query, durationMs,
                    maxDurationDiffOverride = 40.0,
                    strictTextForExtendedDur = true
                )
                if (relaxedExtended.isNotEmpty()) return relaxedExtended
            }
        }
        return emptyList()
    }

    private fun querySearch(query: NormalizedLyricsQuery, durationMs: Long): LrcLibTrackDto? =
        querySearchCandidates(query, durationMs).firstOrNull()

    private fun queryBroadSearchCandidates(query: NormalizedLyricsQuery, durationMs: Long): List<LrcLibTrackDto> {
        val queriesToTry = buildList {
            if (query.artistName.isNotBlank()) {
                add("${query.artistName} ${query.trackName}".trim())
                if (query.primaryArtistName.isNotBlank() && query.primaryArtistName != query.artistName) {
                    add("${query.primaryArtistName} ${query.trackName}".trim())
                }
                val foldedArtist = foldLatinAccents(query.primaryArtistName.ifBlank { query.artistName })
                val foldedTitle = foldLatinAccents(query.trackName)
                if (foldedArtist != query.artistName || foldedTitle != query.trackName) {
                    add("$foldedArtist $foldedTitle".trim())
                }
            }
            add(query.trackName)
            if (query.baseTrackName != query.trackName) {
                if (query.primaryArtistName.isNotBlank()) {
                    add("${query.primaryArtistName} ${query.baseTrackName}".trim())
                }
                add(query.baseTrackName)
            }
        }.filter { it.isNotBlank() }.distinct()

        val allCollected = mutableListOf<LrcLibTrackDto>()
        for (q in queriesToTry) {
            val urlBuilder = "$baseUrl/api/search".toHttpUrlOrNull()?.newBuilder() ?: continue
            urlBuilder.addQueryParameter("q", q)

            val body = executeLrcLibGet(urlBuilder.build()) ?: continue
            val candidates = json.decodeFromString<List<LrcLibTrackDto>>(body)
                .filter { it.hasUsableLyrics() }
            val ranked = pickRankedCandidates(candidates, query, durationMs)
            if (ranked.isNotEmpty()) return ranked
            allCollected.addAll(candidates)
        }

        if (allCollected.isNotEmpty()) {
            val extended = pickRankedCandidates(
                allCollected, query, durationMs,
                maxDurationDiffOverride = 40.0,
                strictTextForExtendedDur = true
            )
            if (extended.isNotEmpty()) return extended
        }

        // For Slowed/Reverb/SpeedUp/Nightcore uploads where length changed vs album version,
        // retry scoring accumulated candidates with relaxed duration tolerance and strict text match.
        if (query.isTempoModified && allCollected.isNotEmpty()) {
            return pickRankedCandidates(allCollected, query, durationMs, relaxDurationForTempoEdit = true)
        }
        return emptyList()
    }

    private fun queryBroadSearch(query: NormalizedLyricsQuery, durationMs: Long): LrcLibTrackDto? =
        queryBroadSearchCandidates(query, durationMs).firstOrNull()

    /**
     * Picks the candidate that is really the same song:
     * 1) title must match (token similarity, guarding single-word homonyms),
     * 2) artist must match when known,
     * 3) duration must be close when both sides know it,
     * 4) instrumental stubs are filtered out unless the query asks for an instrumental.
     * Among valid matches: word-sync > line-sync > plain lyrics.
     */
    internal fun pickBestCandidate(
        candidates: List<LrcLibTrackDto>,
        query: NormalizedLyricsQuery,
        durationMs: Long,
        relaxDurationForTempoEdit: Boolean = false
    ): LrcLibTrackDto? = pickRankedCandidates(
        candidates = candidates,
        query = query,
        durationMs = durationMs,
        relaxDurationForTempoEdit = relaxDurationForTempoEdit,
        limit = 1
    ).firstOrNull()

    internal fun pickRankedCandidates(
        candidates: List<LrcLibTrackDto>,
        query: NormalizedLyricsQuery,
        durationMs: Long,
        relaxDurationForTempoEdit: Boolean = false,
        maxDurationDiffOverride: Double? = null,
        strictTextForExtendedDur: Boolean = false,
        prioritizeDtoId: Long? = null,
        limit: Int = 5
    ): List<LrcLibTrackDto> {
        if (candidates.isEmpty()) return emptyList()
        val targetDurationSec = if (durationMs > 0L) durationMs / 1000.0 else null
        val queryTokens = tokenize(query.trackName)
        val baseTitle = query.baseTrackName.ifBlank { query.trackName }
        val maxDurDiff = when {
            relaxDurationForTempoEdit -> 90.0
            maxDurationDiffOverride != null -> maxDurationDiffOverride
            else -> MAX_DURATION_DIFF_SEC
        }

        data class Scored(
            val dto: LrcLibTrackDto,
            val score: Double,
            val durationDiff: Double,
            val modifierPenalized: Boolean
        )

        val scored = candidates.mapNotNull { dto ->
            if (!query.isInstrumentalQuery) {
                if (INST_VERSION_REGEX.containsMatchIn(dto.trackName) || dto.isPlaceholderInstrumentalLyrics()) {
                    return@mapNotNull null
                }
            }

            val rawCandTitle = dto.trackName.trim()
            val dashParts = DASH_SPLIT_REGEX.split(rawCandTitle, limit = 2)
            val unprefixedCandTitle = if (
                dashParts.size == 2 &&
                dashParts[0].isNotBlank() &&
                dashParts[1].isNotBlank() &&
                (tokenSimilarity(dashParts[0], dto.artistName) >= 0.7 ||
                    (query.artistName.isNotBlank() && tokenSimilarity(dashParts[0], query.artistName) >= 0.7) ||
                    (query.primaryArtistName.isNotBlank() && tokenSimilarity(dashParts[0], query.primaryArtistName) >= 0.7))
            ) {
                dashParts[1].trim()
            } else {
                rawCandTitle
            }

            val cleanedCandidateTitle = cleanTitleRemainder(unprefixedCandTitle)
            val titleSimPrimary = maxOf(
                tokenSimilarity(query.trackName, rawCandTitle),
                tokenSimilarity(query.trackName, unprefixedCandTitle),
                tokenSimilarity(query.trackName, cleanedCandidateTitle)
            )
            val titleSimBase = if (baseTitle != query.trackName) {
                maxOf(
                    tokenSimilarity(baseTitle, rawCandTitle),
                    tokenSimilarity(baseTitle, unprefixedCandTitle),
                    tokenSimilarity(baseTitle, cleanedCandidateTitle)
                ) * 0.92
            } else 0.0
            val titleSim = maxOf(titleSimPrimary, titleSimBase)
            val minTitleReq = if (relaxDurationForTempoEdit || strictTextForExtendedDur) 0.85 else MIN_TITLE_SIMILARITY
            if (titleSim < minTitleReq) return@mapNotNull null

            if (queryTokens.size == 1) {
                val candTokens = tokenize(cleanedCandidateTitle.ifBlank { unprefixedCandTitle })
                if (candTokens.size > 3 && queryTokens.intersect(candTokens).size.toDouble() / candTokens.size < 0.45) {
                    return@mapNotNull null
                }
            }

            val artistSim = if (query.artistName.isNotBlank()) {
                val primaryArt = query.primaryArtistName.ifBlank { query.artistName }
                val sim = maxOf(
                    tokenSimilarity(query.artistName, dto.artistName),
                    tokenSimilarity(primaryArt, dto.artistName),
                    tokenSimilarity(query.artistName, "${dto.artistName} ${dto.trackName}")
                )
                val minArtReq = when {
                    relaxDurationForTempoEdit -> 0.8
                    strictTextForExtendedDur -> 0.7
                    else -> MIN_ARTIST_SIMILARITY
                }
                if (sim < minArtReq) return@mapNotNull null
                sim
            } else 0.5

            val durationDiff = if (targetDurationSec != null && dto.duration != null) {
                abs(dto.duration - targetDurationSec)
            } else -1.0
            if (durationDiff > maxDurDiff) return@mapNotNull null
            // Without artist, unknown/blurry duration is too risky (common titles like "Intro").
            if (query.artistName.isBlank() && (durationDiff < 0 || durationDiff > 5.0) && titleSim < 0.99) {
                return@mapNotNull null
            }

            val durationScore = if (durationDiff >= 0) {
                val exactTierBoost = if (durationDiff <= 2.5) 0.55 else 0.0
                exactTierBoost + (1.0 - (durationDiff / maxDurDiff).coerceAtMost(1.0)) * 1.8
            } else 0.4

            val syncBonus = when {
                dto.hasWordSyncLyrics() -> 0.40
                !dto.syncedLyrics.isNullOrBlank() -> 0.22
                else -> 0.0
            }
            val instPenalty = if (!query.isInstrumentalQuery && dto.instrumental) -2.0 else 0.0
            val modifierMismatchPenalty = if (
                !query.allowVersionModifiers &&
                VERSION_MODIFIER_REGEX.containsMatchIn("${dto.trackName} ${dto.artistName}")
            ) {
                -2.4
            } else 0.0
            val videoVersionBonus = if (
                query.preferVideoVersion &&
                VIDEO_VERSION_HINT_REGEX.containsMatchIn(dto.trackName)
            ) {
                0.25
            } else 0.0
            val exactBonus = if (prioritizeDtoId != null && dto.id == prioritizeDtoId) 0.15 else 0.0

            Scored(
                dto,
                titleSim * 2.0 + artistSim * 1.5 + durationScore + syncBonus +
                    instPenalty + modifierMismatchPenalty + videoVersionBonus + exactBonus,
                durationDiff,
                modifierMismatchPenalty < 0.0
            )
        }.sortedByDescending { it.score }

        val topScore = scored.firstOrNull()?.score ?: return emptyList()
        val topModPenalized = scored.first().modifierPenalized
        val out = ArrayList<LrcLibTrackDto>(limit)
        val seenSignatures = HashSet<String>()
        for (item in scored) {
            if (out.isNotEmpty()) {
                if (!topModPenalized && item.modifierPenalized) continue
                if (item.score < topScore - 0.85) break
            }
            val sig = buildCandidateSignature(item.dto)
            if (seenSignatures.add(sig)) {
                out.add(item.dto)
                if (out.size >= limit) break
            }
        }
        return out
    }

    private fun buildCandidateSignature(dto: LrcLibTrackDto): String {
        val syncedHead = dto.syncedLyrics?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.take(3)
            ?.joinToString("|")
            .orEmpty()
        return if (syncedHead.isNotEmpty()) {
            "s:${syncedHead}:${dto.duration?.toInt() ?: -1}"
        } else {
            "id:${dto.id}"
        }
    }

    private fun tokenSimilarity(a: String, b: String): Double {
        val ta = tokenize(a)
        val tb = tokenize(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val common = ta.intersect(tb).size.toDouble()
        return common / minOf(ta.size, tb.size).toDouble() * 0.7 +
            common / maxOf(ta.size, tb.size).toDouble() * 0.3
    }

    private fun tokenize(s: String): Set<String> =
        foldLatinAccents(s)
            .lowercase()
            .replace('ё', 'е')
            .replace('’', '\'')
            .replace('ʻ', '\'')
            .replace("'", "")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .split(' ')
            .filter { it.isNotBlank() && it !in STOP_WORDS }
            // CJK scripts have no spaces: compare per character instead of per word
            .flatMap { word -> if (CJK_REGEX.containsMatchIn(word)) word.map { it.toString() } else listOf(word) }
            .toSet()

    private fun foldLatinAccents(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                'ł' -> sb.append('l')
                'Ł' -> sb.append('L')
                'ø' -> sb.append('o')
                'Ø' -> sb.append('O')
                'ß' -> sb.append("ss")
                in '\u00C0'..'\u024F' -> {
                    val nfd = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
                    for (c in nfd) {
                        if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) {
                            sb.append(c)
                        }
                    }
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Fallback source with strong coverage of Japanese / Chinese / Korean / Eastern European and
     * western tracks. Fetches both NetEase `yrc` word-by-word karaoke (`yv=1`) and `lrc` line-sync.
     */
    private fun queryNetEase(query: NormalizedLyricsQuery, durationMs: Long): LrcLibTrackDto? {
        val targetSec = if (durationMs > 0L) durationMs / 1000.0 else null
        val primaryArt = query.primaryArtistName.ifBlank { query.artistName }
        val baseTitle = query.baseTrackName.ifBlank { query.trackName }
        val queries = buildList {
            if (query.artistName.isNotBlank()) {
                add("${query.artistName} ${query.trackName}")
                if (primaryArt != query.artistName) add("$primaryArt ${query.trackName}")
            }
            add(query.trackName)
            if (baseTitle != query.trackName) {
                if (primaryArt.isNotBlank()) add("$primaryArt $baseTitle")
                add(baseTitle)
            }
        }.filter { it.isNotBlank() }.distinct()

        for (q in queries) {
            val searchUrl = "$neteaseBaseUrl/api/search/get".toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("s", q)
                ?.addQueryParameter("type", "1")
                ?.addQueryParameter("limit", "12")
                ?.build() ?: continue
            val songs = ((neteaseGet(searchUrl.toString()) as? JsonObject)
                ?.get("result") as? JsonObject)
                ?.get("songs") as? JsonArray
                ?: continue

            val best = songs.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (!query.isInstrumentalQuery && INST_VERSION_REGEX.containsMatchIn(name)) {
                    return@mapNotNull null
                }
                val artists = (obj["artists"] as? JsonArray)
                    ?.mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                val joinedArtists = artists.joinToString(" ")
                val durSec = (obj["duration"] as? JsonPrimitive)?.longOrNull?.div(1000.0)

                val cleanedName = cleanTitleRemainder(name)
                val titleSim = maxOf(
                    tokenSimilarity(query.trackName, name),
                    tokenSimilarity(query.trackName, cleanedName),
                    if (baseTitle != query.trackName) tokenSimilarity(baseTitle, cleanedName) * 0.92 else 0.0
                )
                val artistSim = if (query.artistName.isBlank()) 0.0
                else maxOf(
                    artists.maxOfOrNull { maxOf(tokenSimilarity(query.artistName, it), tokenSimilarity(primaryArt, it)) } ?: 0.0,
                    tokenSimilarity(query.artistName, joinedArtists),
                    tokenSimilarity(primaryArt, joinedArtists)
                )
                val diff = if (targetSec != null && durSec != null) abs(durSec - targetSec) else null

                val ok = when {
                    diff != null && diff > MAX_DURATION_DIFF_SEC -> false
                    diff != null && diff <= 3.0 -> titleSim >= MIN_TITLE_SIMILARITY
                    else -> titleSim >= MIN_TITLE_SIMILARITY &&
                        (query.artistName.isBlank() || artistSim >= MIN_ARTIST_SIMILARITY)
                }
                if (!ok) return@mapNotNull null
                val durScore = if (diff != null) 1.0 - diff / MAX_DURATION_DIFF_SEC else 0.3
                Triple(id, titleSim * 2.0 + artistSim * 1.5 + durScore, Pair(name, artists.firstOrNull().orEmpty()) to durSec)
            }.sortedByDescending { it.second }

            var plainCandidate: LrcLibTrackDto? = null
            for ((id, _, meta) in best.take(5)) {
                val lyricUrl = "$neteaseBaseUrl/api/song/lyric?id=$id&lv=1&kv=1&tv=-1&yv=1"
                val lyricJson = neteaseGet(lyricUrl) as? JsonObject ?: continue

                val yrcRaw = ((lyricJson["yrc"] as? JsonObject)?.get("lyric") as? JsonPrimitive)?.contentOrNull
                    ?.let(::stripCreditLines)
                    ?.takeIf { it.isNotBlank() && !isNetEasePlaceholder(it) }
                val yrcLines = yrcRaw?.let(LrcParser::parse).orEmpty()

                val lrcRaw = ((lyricJson["lrc"] as? JsonObject)?.get("lyric") as? JsonPrimitive)?.contentOrNull
                    ?.let(::stripCreditLines)
                    ?.takeIf { it.isNotBlank() && !isNetEasePlaceholder(it) }
                val lrcLines = lrcRaw?.let(LrcParser::parse).orEmpty()

                if (yrcLines.isNotEmpty() && yrcLines.any { it.words.isNotEmpty() }) {
                    return LrcLibTrackDto(
                        id = id,
                        trackName = meta.first.first,
                        artistName = meta.first.second,
                        duration = meta.second,
                        hasWordSync = true,
                        syncedLyrics = lrcRaw,
                        lyricsfile = yrcRaw,
                        plainLyrics = yrcLines.joinToString("\n") { it.text }.trim()
                    )
                }
                if (lrcLines.isNotEmpty()) {
                    return LrcLibTrackDto(
                        id = id,
                        trackName = meta.first.first,
                        artistName = meta.first.second,
                        duration = meta.second,
                        syncedLyrics = lrcRaw,
                        plainLyrics = lrcRaw?.lines()
                            ?.joinToString("\n") { it.replace(LRC_TIMESTAMP_REGEX, "").trim() }
                            ?.trim()
                    )
                }
                if (plainCandidate == null && lrcRaw != null) {
                    plainCandidate = LrcLibTrackDto(
                        id = id,
                        trackName = meta.first.first,
                        artistName = meta.first.second,
                        duration = meta.second,
                        syncedLyrics = null,
                        plainLyrics = lrcRaw
                    )
                }
            }
            if (plainCandidate != null) return plainCandidate
        }
        return null
    }

    /**
     * Last-resort plain-lyrics lookup via `api.lyrics.ovh/v1/{artist}/{title}` when LRCLIB & NetEase
     * both miss. Requires a known artist name to avoid spurious matches.
     */
    private fun queryLyricsOvh(query: NormalizedLyricsQuery): LrcLibTrackDto? {
        val base = lyricsOvhBaseUrl?.takeIf { it.isNotBlank() } ?: return null
        if (query.artistName.isBlank() || query.trackName.isBlank()) return null

        val artistVariants = listOf(query.artistName, query.primaryArtistName)
            .filter { it.isNotBlank() }
            .distinct()
        val titleVariants = listOf(query.trackName, query.baseTrackName)
            .filter { it.isNotBlank() }
            .distinct()

        for (artist in artistVariants) {
            for (title in titleVariants) {
                val url = base.toHttpUrlOrNull()?.newBuilder()
                    ?.addPathSegment("v1")
                    ?.addPathSegment(artist)
                    ?.addPathSegment(title)
                    ?.build() ?: continue

                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()

                val body = httpClient.newCall(request).execute().use { response ->
                    if (response.code == 404) null
                    else if (!response.isSuccessful) throw IOException("Lyrics.ovh HTTP ${response.code}")
                    else response.body?.string()?.takeIf { it.isNotBlank() }
                } ?: continue

                val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: continue
                val lyrics = (obj["lyrics"] as? JsonPrimitive)?.contentOrNull?.trim()
                if (!lyrics.isNullOrBlank()) {
                    return LrcLibTrackDto(
                        id = 0L,
                        trackName = title,
                        artistName = artist,
                        plainLyrics = lyrics
                    )
                }
            }
        }
        return null
    }

    private fun isNetEasePlaceholder(text: String): Boolean {
        val compact = text.replace(LRC_TIMESTAMP_REGEX, "").trim()
        return compact.isEmpty() ||
            compact.equals("纯音乐，请欣赏", ignoreCase = true) ||
            compact.contains("纯音乐，请欣赏")
    }

    private fun neteaseGet(url: String): JsonElement? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
            .header("Referer", "$neteaseBaseUrl/")
            .get()
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (response.code == 404) return@use null
            if (!response.isSuccessful) throw IOException("NetEase HTTP ${response.code}")
            val body = response.body?.string()?.takeIf { it.isNotBlank() } ?: return@use null
            runCatching { json.parseToJsonElement(body) }.getOrNull()
        }
    }

    /** Removes "作词 : X" / "作曲 : X" style credit lines that NetEase prepends. */
    private fun stripCreditLines(lrc: String): String =
        lrc.lines().filterNot { CREDIT_LINE_REGEX.containsMatchIn(it) }.joinToString("\n").trim()

    private fun LrcLibTrackDto.hasWordSyncLyrics(): Boolean =
        !lyricsfile.isNullOrBlank() && (hasWordSync || lyricsfile.contains("words:") || lyricsfile.contains("]("))

    private fun LrcLibTrackDto.hasSyncedOrWordLyrics(): Boolean =
        hasWordSyncLyrics() || !syncedLyrics.isNullOrBlank()

    private fun LrcLibTrackDto.isPlaceholderInstrumentalLyrics(): Boolean {
        if (hasWordSyncLyrics() || !syncedLyrics.isNullOrBlank()) {
            val cleaned = syncedLyrics.orEmpty().replace(LRC_TIMESTAMP_REGEX, "").trim()
            if (cleaned.equals("inst", ignoreCase = true) || cleaned.equals("instrumental", ignoreCase = true)) {
                return true
            }
            return false
        }
        val plain = plainLyrics?.trim().orEmpty()
        return plain.equals("inst", ignoreCase = true) || plain.equals("instrumental", ignoreCase = true)
    }

    private fun LrcLibTrackDto.hasUsableLyrics(): Boolean =
        instrumental || !lyricsfile.isNullOrBlank() || !syncedLyrics.isNullOrBlank() || !plainLyrics.isNullOrBlank()

    private fun readFromCache(cacheKey: String): LyricsFetchResult? {
        val file = lyricsCacheDir?.let { File(it, "$cacheKey.json") } ?: return null
        if (!file.isFile) return null
        return try {
            val payload = json.decodeFromString<CachedLyricsPayload>(file.readText(Charsets.UTF_8))
            if (payload.notFound) {
                val ageMs = nowMs() - payload.cachedAtMs
                if (ageMs in 0L until NOT_FOUND_TTL_MS) {
                    LyricsFetchResult.NotFound
                } else {
                    null
                }
            } else {
                val wordLines = payload.lyricsFile?.let(LrcParser::parse).orEmpty()
                val syncedLines = if (wordLines.isNotEmpty()) {
                    wordLines
                } else {
                    payload.syncedLyrics?.let(LrcParser::parse).orEmpty()
                }
                val plain = payload.plainLyrics?.trim()?.takeIf { it.isNotBlank() }
                if (!payload.instrumental && syncedLines.isEmpty() && plain == null) {
                    null
                } else {
                    val restoredSource = runCatching { LyricsSource.valueOf(payload.sourceName) }
                        .getOrDefault(LyricsSource.CACHE)
                    val restoredAlternates = payload.alternateCandidates.mapNotNull { cand ->
                        val cWords = cand.lyricsFile?.let(LrcParser::parse).orEmpty()
                        val cSynced = if (cWords.isNotEmpty()) cWords else cand.syncedLyrics?.let(LrcParser::parse).orEmpty()
                        if (cSynced.isEmpty()) null
                        else LyricsCandidate(
                            id = cand.id,
                            syncedLines = cSynced,
                            plainLyrics = cand.plainLyrics,
                            source = runCatching { LyricsSource.valueOf(cand.sourceName) }.getOrDefault(restoredSource),
                            durationSec = cand.durationSec,
                            isInstrumental = cand.instrumental
                        )
                    }
                    LyricsFetchResult.Found(
                        syncedLines = syncedLines,
                        plainLyrics = plain,
                        source = restoredSource,
                        isInstrumental = payload.instrumental,
                        candidateDurationSec = payload.candidateDurationSec,
                        isTempoModified = payload.isTempoModified,
                        alternateCandidates = restoredAlternates
                    )
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun writeToCache(cacheKey: String, payload: CachedLyricsPayload) {
        val dir = lyricsCacheDir ?: return
        val file = File(dir, "$cacheKey.json")
        try {
            file.writeText(json.encodeToString(payload), Charsets.UTF_8)
            trimDiskCache(dir)
        } catch (_: Exception) {
            // Disk cache failure is non-fatal
        }
    }

    private fun trimDiskCache(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
        if (files.size <= MAX_CACHE_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHE_FILES)
            .forEach { it.delete() }
    }

    private fun buildCacheKey(track: AudioTrack): String {
        val normalized = normalizeQuery(track.title, track.artist)
        val durBucket = if (track.durationMs > 0L) track.durationMs / 2000L else 0L
        val raw = "v6|${normalized.artistName.lowercase()}|${normalized.trackName.lowercase()}|${track.id}|d$durBucket"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    internal data class NormalizedLyricsQuery(
        val trackName: String,
        val artistName: String,
        val primaryArtistName: String = artistName,
        val baseTrackName: String = trackName,
        val isTempoModified: Boolean = false,
        val isInstrumentalQuery: Boolean = false,
        val preferVideoVersion: Boolean = false,
        val allowVersionModifiers: Boolean = false
    )

    companion object {
        const val DEFAULT_BASE_URL = "https://lrclib.net"
        const val DEFAULT_LYRICS_OVH_BASE_URL = "https://api.lyrics.ovh"
        private const val MAX_CACHE_FILES = 250
        private const val NOT_FOUND_TTL_MS = 3L * 24L * 60L * 60L * 1000L
        private const val MIN_TITLE_SIMILARITY = 0.6
        private const val MIN_ARTIST_SIMILARITY = 0.5
        private const val MAX_DURATION_DIFF_SEC = 18.0
        private val STOP_WORDS = setOf("the", "a", "an")
        private const val NETEASE_BASE_URL = "https://music.163.com"
        private val CJK_REGEX = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}]""")
        private val LRC_TIMESTAMP_REGEX = Regex("""\[\d{1,2}:\d{1,2}(?:[.:]\d{1,3})?]""")
        private val CREDIT_LINE_REGEX = Regex(
            """^\s*(?:\[[\d:.]+]\s*)?(?:作词|作曲|编曲|制作人|作詞|編曲|混音|和声|吉他|贝斯|鼓|录音|母带|监制|出品|Lyricist|Composer|Arranger|Producer)\s*[:：]"""
        )
        private const val USER_AGENT = "MusicPlayerAndroid/1.0 (https://github.com/music-player-android)"

        private val TOPIC_SUFFIX_REGEX = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)
        private val CHANNEL_AND_PREFIX_REGEX = Regex(
            """^.+\b(?:TV|Records|Music|Channel|Official|Media|Label)\s+and\s+""",
            RegexOption.IGNORE_CASE
        )
        private val VEVO_SUFFIX_REGEX = Regex("""VEVO$""", RegexOption.IGNORE_CASE)
        private val OFFICIAL_ARTIST_REGEX = Regex("""\s*\b(?:official|music)\b$""", RegexOption.IGNORE_CASE)
        private val DASH_SPLIT_REGEX = Regex("""\s+[-–—]\s+""")
        private val MULTI_ARTIST_SPLIT_REGEX = Regex(
            """\s*(?:,|;|&|×|·|\s+/\s+|\s+\+\s+|\s+x\s+|\s+(?:feat|ft|with)\.?\s+)\s*""",
            RegexOption.IGNORE_CASE
        )
        private val CJK_QUOTE_SPLIT_REGEX = Regex("""^(.*?)[「『]([^「」『』]+)[」』]$""")
        private val CJK_BRACKET_TAG_REGEX = Regex(
            """【[^】]*(?:mv|music\s*video|official|lyric|audio|full|live|cover|pv|sub|公式|歌詞|和訳|中字)[^】]*】""",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_VIDEO_SUFFIX_REGEX = Regex(
            """\s+(?:official\s+(?:music\s+)?(?:video|audio|mv|lyric\s+video)|music\s+video|lyric\s+video)\s*$""",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_BY_ARTIST_REGEX = Regex("""\s+\bby\s+([^(\[\-]+)$""", RegexOption.IGNORE_CASE)
        private val PIPE_TRAILING_REGEX = Regex("""\s*(?:\||//).*$""")
        private val VIDEO_TAG_REGEX = Regex(
            """\((?:official\s*(?:music\s*|lyric\s*|visualizer\s*|audio\s*)?(?:video|audio|mv|clip)?|lyric(?:s)?(?:\s*video)?|color\s*coded(?:\s*lyrics?)?|eng\s*sub|romaji|kanji|han/rom/eng|sub\s*esp|visualizer|hd|4k|hq|audio(?:\s*only)?|live(?:\s+[^)]*)?|acoustic(?:\s+version)?|unplugged|remix|remaster(?:ed)?(?:\s+\d{4})?|slowed(?:\s*[+&]\s*reverb)?|speed\s*up|sped\s*up|nightcore|8d\s*audio|bass\s*boosted|cover(?:\s+by\s+[^)]+)?|explicit|clean|radio\s*edit|single\s*version|album\s*version|extended(?:\s*mix)?|full\s*ver\.?|full\s*version|tv\s*size|прем'?єра(?:\s+\d{4})?|офіційне\s+відео|офіційний\s+кліп|кліп|лірик\s*відео|текст(?:\s+пісні)?|аудіо|акустика)\)""",
            RegexOption.IGNORE_CASE
        )
        private val BRACKET_TAG_REGEX = Regex(
            """\[(?:official\s*(?:music\s*|lyric\s*|visualizer\s*|audio\s*)?(?:video|audio|mv|clip)?|lyric(?:s)?(?:\s*video)?|color\s*coded(?:\s*lyrics?)?|eng\s*sub|visualizer|hd|4k|hq|audio(?:\s*only)?|live(?:\s+[^\]]*)?|acoustic(?:\s+version)?|remaster(?:ed)?(?:\s+\d{4})?|slowed(?:\s*[+&]\s*reverb)?|speed\s*up|sped\s*up|nightcore|explicit|clean|radio\s*edit|full\s*ver\.?|tv\s*size|прем'?єра(?:\s+\d{4})?|офіційне\s+відео|кліп|аудіо|текст)]""",
            RegexOption.IGNORE_CASE
        )
        private val VERSION_DASH_SUFFIX_REGEX = Regex(
            """^(?:radio\s*edit|remix|acoustic(?:\s+version)?|live(?:\s+.*)?|instrumental|extended(?:\s*mix)?|slowed(?:\s*[+&]\s*reverb)?|sped\s*up|speed\s*up|nightcore|cover|remaster(?:ed)?(?:\s+\d{4})?|part\s+\d+|from\s+.+)$""",
            RegexOption.IGNORE_CASE
        )
        private val TEMPO_MODIFIED_REGEX = Regex(
            """\b(?:slowed|reverb|sped\s*up|speed\s*up|nightcore|8d\s*audio)\b""",
            RegexOption.IGNORE_CASE
        )
        private val FEAT_REGEX = Regex("""\s*(?:\(|\[)\s*(?:feat\.?|ft\.?|prod\.?|with)\s+[^)\]]+(?:\)|\])""", RegexOption.IGNORE_CASE)
        private val INLINE_FEAT_TRAILING_REGEX = Regex("""\s+\b(?:feat\.?|ft\.?|prod\.\s+by)\s+.+$""", RegexOption.IGNORE_CASE)
        private val EXTRA_PAREN_REGEX = Regex("""\s*[\(\[](?:from\s+["'«][^)\]]+|ver\.?[^)\]]*|\d{4})[\)\]]""", RegexOption.IGNORE_CASE)
        private val TRAILING_PAREN_BRACKET_REGEX = Regex("""\s*[\(\[][^)\]]+[\)\]]\s*$""")
        private val COLON_SUBTITLE_REGEX = Regex("""\s*:\s+.+$""")
        private val INST_VERSION_REGEX = Regex(
            """(?:\(|\[|\b)(?:inst\.?|instrumental|off\s*vocal|karaoke|伴奏|オフボーカル)(?:\)|\]|\b)""",
            RegexOption.IGNORE_CASE
        )
        private val VIDEO_VERSION_HINT_REGEX = Regex(
            """\b(?:official\s+(?:music\s+)?video|music\s+video|mv)\b""",
            RegexOption.IGNORE_CASE
        )
        private val VERSION_MODIFIER_REGEX = Regex(
            """\b(?:remix|mix|rmx|rework|bootleg|flip|mashup|cover|tribute|karaoke|parody|ringtone|acoustic|unplugged|live|slowed|reverb|sped\s*up|speed\s*up|nightcore|8d)\b""",
            RegexOption.IGNORE_CASE
        )
        private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    }
}
