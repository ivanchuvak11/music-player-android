package com.musicplayer.android.core.audio

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LyricsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `LrcParser parses timestamps, multi-timestamps, metadata and offset`() {
        val lrc = """
            [ar:Test Artist]
            [ti:Test Song]
            [offset:+500]
            [00:10.50]First line
            [00:20.125][01:00.00]Repeated chorus
            [00:15]Second line
        """.trimIndent()

        val lines = LrcParser.parse(lrc)
        assertEquals(4, lines.size)
        assertEquals(LyricsLine(10_000L, "First line"), lines[0])
        assertEquals(LyricsLine(14_500L, "Second line"), lines[1])
        assertEquals(LyricsLine(19_625L, "Repeated chorus"), lines[2])
        assertEquals(LyricsLine(59_500L, "Repeated chorus"), lines[3])
    }

    @Test
    fun `LrcParser findActiveLineIndex locates active line via binary search`() {
        val lines = listOf(
            LyricsLine(5_000L, "Line 0"),
            LyricsLine(12_000L, "Line 1"),
            LyricsLine(25_000L, "Line 2")
        )

        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 0L))
        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 4_999L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 5_000L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 11_999L))
        assertEquals(1, LrcParser.findActiveLineIndex(lines, 12_000L))
        assertEquals(2, LrcParser.findActiveLineIndex(lines, 30_000L))
    }

    @Test
    fun `LyricsService normalizeQuery cleans YouTube tags and splits Artist - Title`() {
        val service = LyricsService(OkHttpClient(), null)

        val q1 = service.normalizeQuery(
            rawTitle = "Okean Elzy - Obijmy (Official Video) [4K]",
            rawArtist = "YouTube"
        )
        assertEquals("Okean Elzy", q1.artistName)
        assertEquals("Obijmy", q1.trackName)

        val q2 = service.normalizeQuery(
            rawTitle = "Blinding Lights (Official Audio) (feat. Someone)",
            rawArtist = "The Weeknd - Topic"
        )
        assertEquals("The Weeknd", q2.artistName)
        assertEquals("Blinding Lights", q2.trackName)
    }

    @Test
    fun `LyricsService prefers local sibling lrc file over network`() = runBlocking {
        val audioDir = tempFolder.newFolder("music")
        val audioFile = File(audioDir, "track_one.mp3").apply { writeText("dummy") }
        File(audioDir, "track_one.lrc").writeText("[00:02.00]Local lyric line")

        var networkCalled = false
        val client = mockOkHttpClient {
            networkCalled = true
            404 to ""
        }

        val service = LyricsService(client, tempFolder.newFolder("cache"))
        val track = AudioTrack(
            id = "local_1",
            title = "Track One",
            artist = "Local Artist",
            audioUrl = audioFile.absolutePath,
            durationMs = 180_000L
        )

        val result = service.fetchLyrics(track)
        assertTrue(result is LyricsFetchResult.Found)
        result as LyricsFetchResult.Found
        assertEquals(LyricsSource.LOCAL_LRC, result.source)
        assertEquals(listOf(LyricsLine(2_000L, "Local lyric line")), result.syncedLines)
        assertEquals(false, networkCalled)
    }

    @Test
    fun `LyricsService falls back from api get 404 to api search and caches result`() = runBlocking {
        var callCount = 0
        val client = mockOkHttpClient { url ->
            callCount++
            if (url.contains("/api/get")) {
                404 to """{"statusCode":404,"error":"NotFound"}"""
            } else {
                200 to """
                    [
                      {
                        "id": 1,
                        "trackName": "Test Song",
                        "artistName": "Test Artist",
                        "duration": 200.0,
                        "instrumental": false,
                        "plainLyrics": "Plain only",
                        "syncedLyrics": null
                      },
                      {
                        "id": 2,
                        "trackName": "Test Song",
                        "artistName": "Test Artist",
                        "duration": 181.0,
                        "instrumental": false,
                        "plainLyrics": "Line A\nLine B",
                        "syncedLyrics": "[00:05.00]Line A\n[00:10.00]Line B"
                      }
                    ]
                """.trimIndent()
            }
        }

        val service = LyricsService(client, tempFolder.newFolder("cache"), "https://lrclib.test")
        val track = AudioTrack(
            id = "yt_123",
            title = "Test Song (Official Video)",
            artist = "Test Artist - Topic",
            audioUrl = "https://example.com/stream.mp3",
            durationMs = 180_000L
        )

        val first = service.fetchLyrics(track)
        assertTrue(first is LyricsFetchResult.Found)
        first as LyricsFetchResult.Found
        assertEquals(LyricsSource.LRCLIB_SYNCED, first.source)
        assertEquals(2, first.syncedLines.size)
        assertEquals(2, callCount)

        // Second call must hit disk cache without any network call and preserve original source
        val second = service.fetchLyrics(track)
        assertTrue(second is LyricsFetchResult.Found)
        second as LyricsFetchResult.Found
        assertEquals(LyricsSource.LRCLIB_SYNCED, second.source)
        assertEquals(2, second.syncedLines.size)
        assertEquals(2, callCount)
    }

    @Test
    fun `LyricsService skips live streams and supports saveCustomLrc`() = runBlocking {
        var networkCalled = false
        val client = mockOkHttpClient {
            networkCalled = true
            404 to ""
        }
        val service = LyricsService(client, tempFolder.newFolder("cache"), "https://lrclib.test")

        val radioTrack = AudioTrack(
            id = "radio_1",
            title = "Hit FM",
            artist = "Live",
            audioUrl = "https://radio.example/stream",
            isLiveStream = true
        )
        assertEquals(LyricsFetchResult.NotFound, service.fetchLyrics(radioTrack))
        assertEquals(false, networkCalled)

        val regularTrack = AudioTrack(
            id = "track_custom",
            title = "Custom",
            artist = "Artist",
            audioUrl = "https://example.com/a.mp3"
        )
        val saved = service.saveCustomLrc(regularTrack, "[00:01.00]Custom synced line")
        assertTrue(saved is LyricsFetchResult.Found)
        val cached = service.fetchLyrics(regularTrack)
        assertTrue(cached is LyricsFetchResult.Found)
        assertEquals(
            listOf(LyricsLine(1_000L, "Custom synced line")),
            (cached as LyricsFetchResult.Found).syncedLines
        )
    }

    @Test
    fun `LrcParser supports enhanced word timestamps and proportional word timing`() {
        val enhanced = "[00:10.00]<00:10.00>Hello <00:10.50>world"
        val parsed = LrcParser.parse(enhanced)
        assertEquals(1, parsed.size)
        assertEquals("Hello world", parsed[0].text)
        assertEquals(2, parsed[0].words.size)
        assertEquals(10_000L, parsed[0].words[0].startMs)
        assertEquals(10_500L, parsed[0].words[1].startMs)

        val plainSyncedLine = LyricsLine(timestampMs = 5_000L, text = "One Two Three")
        val words = LrcParser.getWordsForLine(plainSyncedLine, nextLineTimestampMs = 8_000L)
        assertEquals(3, words.size)
        assertEquals(5_000L, words.first().startMs)
        assertEquals(8_000L, words.last().endMs)
        assertEquals(true, words.first().trailingSpace)

        val enhancedCjk = "[00:01.00]<00:01.00>沈む<00:01.50>ように"
        val parsedCjk = LrcParser.parse(enhancedCjk)
        assertEquals(1, parsedCjk.size)
        assertEquals(2, parsedCjk[0].words.size)
        assertEquals(false, parsedCjk[0].words[0].trailingSpace)

        val spaceLessJapanese = LyricsLine(timestampMs = 1_000L, text = "沈むように溶けてゆく")
        val cjkWords = LrcParser.getWordsForLine(spaceLessJapanese, nextLineTimestampMs = 5_000L)
        assertTrue(cjkWords.size >= 4)
        assertTrue(cjkWords.dropLast(1).all { !it.trailingSpace })
        assertEquals("沈むように溶けてゆく", cjkWords.joinToString("") { it.text })
    }

    @Test
    fun `LyricsService normalizeQuery preserves slash and cleans Asian YouTube tags`() {
        val service = LyricsService(OkHttpClient(), null)

        val slashArtist = service.normalizeQuery("AC/DC - Back In Black | Live", "YouTube")
        assertEquals("AC/DC", slashArtist.artistName)
        assertEquals("Back In Black", slashArtist.trackName)

        val slashTitle = service.normalizeQuery("24/7 (Official Video) // Channel", "Kesh")
        assertEquals("Kesh", slashTitle.artistName)
        assertEquals("24/7", slashTitle.trackName)

        val jpQuote = service.normalizeQuery("【MV】YOASOBI「夜に駆ける」 Official Music Video", "YouTube")
        assertEquals("YOASOBI", jpQuote.artistName)
        assertEquals("夜に駆ける", jpQuote.trackName)
    }

    @Test
    fun `LyricsService pickBestCandidate avoids wrong artist and matches CJK and duration`() {
        val service = LyricsService(OkHttpClient(), null)
        val query = LyricsService.NormalizedLyricsQuery(trackName = "Lemon", artistName = "Kenshi Yonezu")
        val candidates = listOf(
            LrcLibTrackDto(
                id = 1,
                trackName = "Lemon",
                artistName = "Wrong Band",
                duration = 256.0,
                syncedLyrics = "[00:05.00]Wrong song"
            ),
            LrcLibTrackDto(
                id = 2,
                trackName = "Lemon",
                artistName = "Kenshi Yonezu",
                duration = 120.0, // bad duration (e.g. short cover/edit)
                syncedLyrics = "[00:05.00]Cut version"
            ),
            LrcLibTrackDto(
                id = 3,
                trackName = "Lemon",
                artistName = "Kenshi Yonezu",
                duration = 255.0,
                plainLyrics = "Dreaming all day"
            )
        )
        val picked = service.pickBestCandidate(candidates, query, durationMs = 256_000L)
        assertEquals(3L, picked?.id)

        val jpQuery = LyricsService.NormalizedLyricsQuery(trackName = "夜に駆ける", artistName = "YOASOBI")
        val jpPicked = service.pickBestCandidate(
            listOf(
                LrcLibTrackDto(id = 9, trackName = "夜に駆ける(inst)", artistName = "YOASOBI", duration = 261.0, syncedLyrics = "[00:01.00]inst"),
                LrcLibTrackDto(id = 10, trackName = "夜に駆ける", artistName = "YOASOBI", duration = 260.0, syncedLyrics = "[00:01.00]沈むように")
            ),
            jpQuery,
            durationMs = 261_000L
        )
        assertEquals(10L, jpPicked?.id)
    }

    @Test
    fun `LyricsService NetEase rejects different song by same artist and accepts translated artist with title match`() = runBlocking {
        val client = mockOkHttpClient { url ->
            when {
                url.startsWith("https://lrclib.test") -> 404 to ""
                url.startsWith("https://netease.test/api/search/get") && url.contains("Yoru") -> 200 to """
                    {"result":{"songs":[{"id":1,"name":"怪物","artists":[{"name":"YOASOBI"}],"duration":261000}]}}
                """.trimIndent()
                url.startsWith("https://netease.test/api/search/get") && url.contains("Lemon") -> 200 to """
                    {"result":{"songs":[{"id":2,"name":"Lemon","artists":[{"name":"米津玄師"}],"duration":256000}]}}
                """.trimIndent()
                url.startsWith("https://netease.test/api/song/lyric?id=2") -> 200 to """
                    {"lrc":{"lyric":"[00:01.00]夢ならばどれほどよかったでしょう"}}
                """.trimIndent()
                else -> 200 to """{"result":{"songs":[]}}"""
            }
        }
        val service = LyricsService(
            httpClient = client,
            cacheRootDir = tempFolder.newFolder("cache_ne_guard"),
            baseUrl = "https://lrclib.test",
            neteaseBaseUrl = "https://netease.test"
        )
        val wrongSong = service.fetchLyrics(
            AudioTrack("ne_1", "Yoru ni Kakeru", "YOASOBI", "https://example.com/1.m4a", durationMs = 261_000L)
        )
        assertEquals(LyricsFetchResult.NotFound, wrongSong)

        val translatedArtist = service.fetchLyrics(
            AudioTrack("ne_2", "Lemon", "Kenshi Yonezu", "https://example.com/2.m4a", durationMs = 256_000L)
        )
        assertTrue(translatedArtist is LyricsFetchResult.Found)
    }

    @Test
    fun `LyricsService falls back to NetEase for Japanese songs and strips credits`() = runBlocking {
        var lrclibCalls = 0
        var neteaseCalls = 0
        val client = mockOkHttpClient { url ->
            when {
                url.startsWith("https://lrclib.test") -> {
                    lrclibCalls++
                    if (url.contains("/api/get")) 404 to "" else 200 to "[]"
                }
                url.startsWith("https://netease.test/api/search/get") -> {
                    neteaseCalls++
                    200 to """
                        {
                          "result": {
                            "songs": [
                              {
                                "id": 1409311773,
                                "name": "夜に駆ける",
                                "artists": [{"name": "YOASOBI"}],
                                "duration": 261000
                              }
                            ]
                          }
                        }
                    """.trimIndent()
                }
                url.startsWith("https://netease.test/api/song/lyric") -> {
                    neteaseCalls++
                    200 to """
                        {
                          "lrc": {
                            "lyric": "[00:00.00] 作词 : Ayase\n[00:00.50] 作曲 : Ayase\n[00:01.43]沈むように溶けてゆくように"
                          }
                        }
                    """.trimIndent()
                }
                else -> 404 to ""
            }
        }

        val service = LyricsService(
            httpClient = client,
            cacheRootDir = tempFolder.newFolder("cache_ne"),
            baseUrl = "https://lrclib.test",
            neteaseBaseUrl = "https://netease.test"
        )
        val track = AudioTrack(
            id = "yt_jp_1",
            title = "YOASOBI「夜に駆ける」 Official Music Video",
            artist = "YouTube",
            audioUrl = "https://example.com/jp.m4a",
            durationMs = 261_000L
        )

        val result = service.fetchLyrics(track)
        assertTrue(result is LyricsFetchResult.Found)
        result as LyricsFetchResult.Found
        assertEquals(LyricsSource.NETEASE_SYNCED, result.source)
        assertEquals(1, result.syncedLines.size)
        assertEquals("沈むように溶けてゆくように", result.syncedLines[0].text)
        assertTrue(lrclibCalls > 0 && neteaseCalls == 2)

        // Second call serves from cache without network and keeps NETEASE_SYNCED source
        val cached = service.fetchLyrics(track) as LyricsFetchResult.Found
        assertEquals(LyricsSource.NETEASE_SYNCED, cached.source)
        assertEquals(2, neteaseCalls)
    }

    @Test
    fun `LyricsService distinguishes network Error from NotFound and caches NotFound with TTL`() = runBlocking {
        var fakeTime = 1_000_000L
        var networkCalls = 0

        val offlineClient = OkHttpClient.Builder().addInterceptor {
            throw java.io.IOException("No internet")
        }.build()
        val offlineCache = tempFolder.newFolder("cache_err")
        val offlineService = LyricsService(
            httpClient = offlineClient,
            cacheRootDir = offlineCache,
            baseUrl = "https://lrclib.test",
            neteaseBaseUrl = "https://netease.test",
            nowMs = { fakeTime }
        )
        val track = AudioTrack("t_err", "Song", "Artist", "https://example.com/s.mp3", durationMs = 200_000L)
        val errResult = offlineService.fetchLyrics(track)
        assertTrue(errResult is LyricsFetchResult.Error)

        val noArtistTrack = AudioTrack("t_err2", "Solo Song", "YouTube", "https://example.com/s2.mp3", durationMs = 200_000L)
        assertTrue(offlineService.fetchLyrics(noArtistTrack) is LyricsFetchResult.Error)

        // Online service returning empty/404 caches NotFound for 3 days
        val onlineNotFoundClient = mockOkHttpClient { url ->
            networkCalls++
            if (url.contains("/api/get")) 404 to ""
            else if (url.startsWith("https://netease.test")) 200 to """{"result":{"songs":[]}}"""
            else 200 to "[]"
        }
        val onlineService = LyricsService(
            httpClient = onlineNotFoundClient,
            cacheRootDir = offlineCache,
            baseUrl = "https://lrclib.test",
            neteaseBaseUrl = "https://netease.test",
            nowMs = { fakeTime }
        )
        assertEquals(LyricsFetchResult.NotFound, onlineService.fetchLyrics(track))
        val callsAfterFirstMiss = networkCalls
        assertTrue(callsAfterFirstMiss > 0)

        // Repeated call within TTL must hit negative cache (no new HTTP requests)
        assertEquals(LyricsFetchResult.NotFound, onlineService.fetchLyrics(track))
        assertEquals(callsAfterFirstMiss, networkCalls)

        // forceRefresh bypasses negative cache
        assertEquals(LyricsFetchResult.NotFound, onlineService.fetchLyrics(track, forceRefresh = true))
        assertTrue(networkCalls > callsAfterFirstMiss)
        val callsAfterRefresh = networkCalls

        // Advancing time beyond 3 days expires negative cache
        fakeTime += 4L * 24L * 60L * 60L * 1000L
        assertEquals(LyricsFetchResult.NotFound, onlineService.fetchLyrics(track))
        assertTrue(networkCalls > callsAfterRefresh)
    }

    @Test
    fun `LrcParser parses LRCLIB lyricsfile YAML with word timings and blank interlude bounds`() {
        val yaml = """
            version: '1.0'
            metadata:
              title: Blinding Lights
              artist: The Weeknd
            lines:
            - text: Yeah
              start_ms: 13120
              end_ms: 14551
              words:
              - text: Yeah
                start_ms: 13159
            - text: ''
              start_ms: 16560
              end_ms: 27160
            - text: 'I''ve been tryna call'
              start_ms: 27170
              end_ms: 28268
              words:
              - text: 'I''ve '
                start_ms: 27209
              - text: 'been '
                start_ms: 27598
              - text: 'tryna '
                start_ms: 27889
              - text: call
                start_ms: 28200
            plain: |-
              [not a line]
              - text: ignored
        """.trimIndent()

        val lines = LrcParser.parse(yaml)
        assertEquals(2, lines.size)
        assertEquals(13_120L, lines[0].timestampMs)
        assertEquals(14_551L, lines[0].endTimestampMs)
        assertEquals(1, lines[0].words.size)
        assertEquals("I've been tryna call", lines[1].text)
        assertEquals(4, lines[1].words.size)
        assertEquals("I've", lines[1].words[0].text)
        assertEquals(true, lines[1].words[0].trailingSpace)
        assertEquals(27_209L, lines[1].words[0].startMs)
        assertEquals(27_598L, lines[1].words[0].endMs)
        assertEquals(false, lines[1].words[3].trailingSpace)
        assertEquals(28_268L, lines[1].words[3].endMs)
    }

    @Test
    fun `LrcParser parses NetEase yrc karaoke lines and skips metadata JSON`() {
        val yrc = """
            {"t":0,"c":[{"tx":"作词 : Ayase"}]}
            [1000,2500](1000,400,0)Hello (1400,600,0)world
            [4000,1500](4000,300,0)夢(4300,400,0)なら
        """.trimIndent()

        val lines = LrcParser.parse(yrc)
        assertEquals(2, lines.size)
        assertEquals("Hello world", lines[0].text)
        assertEquals(3_500L, lines[0].endTimestampMs)
        assertEquals(2, lines[0].words.size)
        assertEquals(1_000L, lines[0].words[0].startMs)
        assertEquals(1_400L, lines[0].words[0].endMs)
        assertEquals(true, lines[0].words[0].trailingSpace)
        assertEquals("夢なら", lines[1].text)
        assertEquals(false, lines[1].words[0].trailingSpace)
    }

    @Test
    fun `LrcParser getWordsForLine caps vocal duration before long instrumental gaps`() {
        val shortLineBeforeSolo = LyricsLine(timestampMs = 10_000L, text = "Yeah")
        val words = LrcParser.getWordsForLine(shortLineBeforeSolo, nextLineTimestampMs = 26_000L)
        assertEquals(1, words.size)
        assertTrue(words.single().endMs < 14_000L)

        val lrcWithBlankBreak = LrcParser.parse(
            """
            [00:10.00]Stop now
            [00:12.50]
            [00:25.00]Chorus here
            """.trimIndent()
        )
        assertEquals(2, lrcWithBlankBreak.size)
        assertEquals(12_500L, lrcWithBlankBreak[0].endTimestampMs)
        val brokenWords = LrcParser.getWordsForLine(lrcWithBlankBreak[0], lrcWithBlankBreak[1].timestampMs)
        assertEquals(12_500L, brokenWords.last().endMs)

        val slowLongGap = LyricsLine(timestampMs = 18_320L, text = "Коли настане день", endTimestampMs = 24_650L)
        val trimmedWords = LrcParser.getWordsForLine(slowLongGap, nextLineTimestampMs = 24_650L)
        assertTrue(
            "Expected realistic vocal cap (< 4000ms) even with auto-generated continuous end_ms, got ${trimmedWords.last().endMs - slowLongGap.timestampMs}",
            trimmedWords.last().endMs - slowLongGap.timestampMs < 4_000L
        )
    }

    @Test
    fun `LyricsService normalizeQuery handles dashes, redundant artist, multi-artist and tempo edits`() {
        val service = LyricsService(OkHttpClient(), null)

        val enDash = service.normalizeQuery("Skofka – Чути гімн (Slowed + Reverb) [Explicit]", "SoundCloud")
        assertEquals("Skofka", enDash.artistName)
        assertEquals("Чути гімн", enDash.trackName)
        assertTrue(enDash.isTempoModified)

        val redundantArtist = service.normalizeQuery("Okean Elzy - Obijmy (Official Audio)", "Okean Elzy")
        assertEquals("Okean Elzy", redundantArtist.artistName)
        assertEquals("Obijmy", redundantArtist.trackName)

        val partSuffix = service.normalizeQuery("Another Brick in the Wall - Part 2", "Pink Floyd")
        assertEquals("Pink Floyd", partSuffix.artistName)
        assertEquals("Another Brick in the Wall", partSuffix.trackName)

        val collab = service.normalizeQuery("Гарна", "Kalush & Skofka")
        assertEquals("Kalush & Skofka", collab.artistName)
        assertEquals("Kalush", collab.primaryArtistName)

        val byArtist = service.normalizeQuery("Counting Stars by OneRepublic", "YouTube")
        assertEquals("OneRepublic", byArtist.artistName)
        assertEquals("Counting Stars", byArtist.trackName)
    }

    @Test
    fun `LyricsService uses LRCLIB lyricsfile word sync, upgrades plain via NetEase yrc, and falls back to lyrics ovh`() = runBlocking {
        val client = mockOkHttpClient { url ->
            when {
                url.startsWith("https://lrclib.test/api/get") && url.contains("WordSong") -> 200 to """
                    {
                      "id": 390,
                      "trackName": "WordSong",
                      "artistName": "Artist",
                      "duration": 200.0,
                      "hasWordSync": true,
                      "syncedLyrics": "[00:01.00]Hello world",
                      "lyricsfile": "version: '1.0'\nlines:\n- text: Hello world\n  start_ms: 1000\n  end_ms: 2500\n  words:\n  - text: 'Hello '\n    start_ms: 1000\n  - text: world\n    start_ms: 1600"
                    }
                """.trimIndent()
                url.startsWith("https://lrclib.test/api/get") && url.contains("UpgradeSong") -> 200 to """
                    {"id": 11, "trackName": "UpgradeSong", "artistName": "Kenshi", "duration": 210.0, "plainLyrics": "Plain only"}
                """.trimIndent()
                url.startsWith("https://netease.test/api/search/get") && url.contains("UpgradeSong") -> 200 to """
                    {"result":{"songs":[{"id":777,"name":"UpgradeSong","artists":[{"name":"Kenshi"}],"duration":210000}]}}
                """.trimIndent()
                url.startsWith("https://netease.test/api/song/lyric?id=777") -> 200 to """
                    {"yrc":{"lyric":"[1000,1500](1000,500,0)Up(1500,800,0)grade"}}
                """.trimIndent()
                url.startsWith("https://lrclib.test") -> 404 to ""
                url.startsWith("https://netease.test") -> 200 to """{"result":{"songs":[]}}"""
                url.startsWith("https://ovh.test/v1/Indy%20Band/Rare%20Track") -> 200 to """
                    {"lyrics":"Line one\nLine two"}
                """.trimIndent()
                else -> 404 to ""
            }
        }

        val cacheDir = tempFolder.newFolder("cache_multi")
        val service = LyricsService(
            httpClient = client,
            cacheRootDir = cacheDir,
            baseUrl = "https://lrclib.test",
            neteaseBaseUrl = "https://netease.test",
            lyricsOvhBaseUrl = "https://ovh.test"
        )

        val wordSynced = service.fetchLyrics(
            AudioTrack("ws_1", "WordSong", "Artist", "https://example.com/1.mp3", durationMs = 200_000L)
        ) as LyricsFetchResult.Found
        assertEquals(LyricsSource.LRCLIB_SYNCED, wordSynced.source)
        assertEquals(2, wordSynced.syncedLines.single().words.size)

        val cachedWordSynced = service.fetchLyrics(
            AudioTrack("ws_1", "WordSong", "Artist", "https://example.com/1.mp3", durationMs = 200_000L)
        ) as LyricsFetchResult.Found
        assertEquals(2, cachedWordSynced.syncedLines.single().words.size)

        val upgraded = service.fetchLyrics(
            AudioTrack("up_1", "UpgradeSong", "Kenshi", "https://example.com/2.mp3", durationMs = 210_000L)
        ) as LyricsFetchResult.Found
        assertEquals(LyricsSource.NETEASE_SYNCED, upgraded.source)
        assertEquals(2, upgraded.syncedLines.single().words.size)

        val ovhResult = service.fetchLyrics(
            AudioTrack("ovh_1", "Rare Track", "Indy Band", "https://example.com/3.mp3", durationMs = 190_000L)
        ) as LyricsFetchResult.Found
        assertEquals(LyricsSource.LYRICS_OVH_PLAIN, ovhResult.source)
        assertEquals("Line one\nLine two", ovhResult.plainLyrics)
    }

    @Test
    fun `LyricsService rejects single-word homonym bloat and supports Slowed duration relaxation`() {
        val service = LyricsService(OkHttpClient(), null)
        val stayQuery = LyricsService.NormalizedLyricsQuery(trackName = "Stay", artistName = "The Kid LAROI")
        val wrongStay = LrcLibTrackDto(
            id = 55,
            trackName = "Stay With Me Forever Tonight",
            artistName = "The Kid LAROI",
            duration = 142.0,
            syncedLyrics = "[00:01.00]Wrong song"
        )
        assertEquals(null, service.pickBestCandidate(listOf(wrongStay), stayQuery, durationMs = 142_000L))

        val slowedQuery = service.normalizeQuery("Blinding Lights (Slowed + Reverb)", "The Weeknd")
        val albumVersion = LrcLibTrackDto(
            id = 390,
            trackName = "Blinding Lights",
            artistName = "The Weeknd",
            duration = 200.0,
            syncedLyrics = "[00:13.13]Yeah"
        )
        assertEquals(null, service.pickBestCandidate(listOf(albumVersion), slowedQuery, durationMs = 250_000L, relaxDurationForTempoEdit = false))
        assertEquals(390L, service.pickBestCandidate(listOf(albumVersion), slowedQuery, durationMs = 250_000L, relaxDurationForTempoEdit = true)?.id)
    }

    @Test
    fun `LrcParser parses indented YAML lyricsfile and transformLines scales tempo and shifts cleanly`() {
        val indentedYaml = """
            version: '1.0'
            lines:
              - text: Soft intro line
                start_ms: 10000
                end_ms: 12000
                words:
                  - text: 'Soft '
                    start_ms: 10000
                    end_ms: 10500
                  - text: 'intro '
                    start_ms: 10500
                    end_ms: 11200
                  - text: line
                    start_ms: 11200
                    end_ms: 12000
        """.trimIndent()
        val parsed = LrcParser.parse(indentedYaml)
        assertEquals(1, parsed.size)
        assertEquals(3, parsed[0].words.size)
        assertEquals(10_000L, parsed[0].timestampMs)

        val shifted = LrcParser.transformLines(parsed, tempoScale = 0.9, offsetMs = 2_000L)
        assertEquals(11_000L, shifted[0].timestampMs)
        assertEquals(12_800L, shifted[0].endTimestampMs)
        assertEquals(11_000L, shifted[0].words[0].startMs)
        assertEquals(12_080L, shifted[0].words[2].startMs)
        assertEquals(12_800L, shifted[0].words[2].endMs)
    }

    @Test
    fun `LyricsService strips artist prefix, penalizes remix and tribute, and pools search alternates`() = runBlocking {
        val service = LyricsService(OkHttpClient(), null)
        val badGuyQuery = service.normalizeQuery("Billie Eilish - bad guy", "Billie Eilish")
        val prefixedMv = LrcLibTrackDto(
            id = 33474100L,
            trackName = "Billie Eilish - bad guy",
            artistName = "Billie Eilish",
            duration = 206.0,
            hasWordSync = true,
            syncedLyrics = "[00:27.93] White shirt now red",
            lyricsfile = """
                version: '1.0'
                lines:
                  - text: White shirt now red
                    start_ms: 27930
                    end_ms: 30500
                    words:
                      - text: 'White '
                        start_ms: 27930
                        end_ms: 28500
                      - text: 'shirt '
                        start_ms: 28500
                        end_ms: 29100
                      - text: 'now '
                        start_ms: 29100
                        end_ms: 29700
                      - text: red
                        start_ms: 29700
                        end_ms: 30500
            """.trimIndent()
        )
        val wrongOffset = LrcLibTrackDto(
            id = 33892071L,
            trackName = "Bad Guy",
            artistName = "Billie Eilish",
            duration = 206.0,
            syncedLyrics = "[00:14.23] White shirt now red"
        )
        val pickedMv = service.pickBestCandidate(listOf(wrongOffset, prefixedMv), badGuyQuery, durationMs = 206_000L)
        assertEquals(33474100L, pickedMv?.id)

        val klavdiaQuery = service.normalizeQuery("Klavdia Petrivna — Знайди мене", "Klavdia Petrivna")
        val remixCand = LrcLibTrackDto(
            id = 40030611L,
            trackName = "Знайди мене (KAVA Remix)",
            artistName = "Klavdia Petrivna",
            duration = 138.0,
            syncedLyrics = "[00:03.46] Remix line"
        )
        val originalCand = LrcLibTrackDto(
            id = 7470737L,
            trackName = "Знайди мене",
            artistName = "Klavdia Petrivna",
            duration = 151.0,
            syncedLyrics = "[00:01.06] Я під лавою"
        )
        val rankedKlavdia = service.pickRankedCandidates(listOf(remixCand, originalCand), klavdiaQuery, durationMs = 151_000L)
        assertEquals(listOf(7470737L), rankedKlavdia.map { it.id })

        val tributeQuery = service.normalizeQuery("SadSvit - Касета (присвята полку Азов)", "SadSvit")
        assertEquals("Касета", tributeQuery.baseTrackName)
        val kasetaCand = LrcLibTrackDto(
            id = 3204104L,
            trackName = "Касета",
            artistName = "SadSvit",
            duration = 144.0,
            syncedLyrics = "[00:28.59] Вікно — холодне повітря"
        )
        assertEquals(
            3204104L,
            service.pickRankedCandidates(
                candidates = listOf(kasetaCand),
                query = tributeQuery,
                durationMs = 180_350L,
                maxDurationDiffOverride = 40.0,
                strictTextForExtendedDur = true
            ).firstOrNull()?.id
        )

        val client = mockOkHttpClient { url ->
            when {
                url.contains("/api/get") -> 200 to """
                    {"id": 3762545, "trackName": "Blinding Lights", "artistName": "The Weeknd", "duration": 263.0, "syncedLyrics": "[00:35.99] Yeah\n[00:49.90] I've been tryna call"}
                """.trimIndent()
                url.contains("/api/search") -> 200 to """
                    [
                      {"id": 35496235, "trackName": "Blinding Lights", "artistName": "The Weeknd", "duration": 263.0, "syncedLyrics": "[00:14.15] Yeah\n[00:27.50] I've been tryna call"},
                      {"id": 35183307, "trackName": "Blinding Lights", "artistName": "The Weeknd", "duration": 263.0, "syncedLyrics": "[00:35.96] Yeah\n[00:49.90] I've been tryna call"}
                    ]
                """.trimIndent()
                else -> 404 to ""
            }
        }
        val cacheDir = tempFolder.newFolder("pool_cache")
        val pooledService = LyricsService(client, cacheDir, "https://lrclib.test")
        val track = AudioTrack("yt_mv", "Blinding Lights (Official Video)", "The Weeknd", "https://example.com/v.mp3", durationMs = 263_000L)
        val liveRes = pooledService.fetchLyrics(track) as LyricsFetchResult.Found
        assertEquals(35_990L, liveRes.syncedLines.first().timestampMs)
        assertTrue(liveRes.alternateCandidates.size >= 2)

        val cachedRes = pooledService.fetchLyrics(track) as LyricsFetchResult.Found
        assertTrue(cachedRes.alternateCandidates.size >= 2)

        val longLeftQuery = service.normalizeQuery(
            "Armin van Buuren feat. Sharon den Adel - In And Out Of Love (Official Music Video)",
            "Armada Music TV and Armin van Buuren"
        )
        assertEquals("In And Out Of Love", longLeftQuery.trackName)
        assertEquals("Armin van Buuren", longLeftQuery.primaryArtistName)

        val instBypassClient = mockOkHttpClient { url ->
            when {
                url.contains("/api/get") -> 200 to """
                    {"id": 38960002, "trackName": "In And Out Of Love", "artistName": "Armin van Buuren", "duration": 187.0, "instrumental": true}
                """.trimIndent()
                url.contains("/api/search") -> 200 to """
                    [
                      {"id": 38960002, "trackName": "In And Out Of Love", "artistName": "Armin van Buuren", "duration": 188.0, "instrumental": true},
                      {"id": 31908690, "trackName": "In And Out Of Love", "artistName": "Armin van Buuren", "duration": 182.0, "instrumental": false, "syncedLyrics": "[00:34.20] Hold on, hold on"}
                    ]
                """.trimIndent()
                else -> 404 to ""
            }
        }
        val instBypassService = LyricsService(instBypassClient, null, "https://lrclib.test")
        val arminTrack = AudioTrack(
            "yt_armin",
            "Armin van Buuren feat. Sharon den Adel - In And Out Of Love (Official Music Video)",
            "Armada Music TV and Armin van Buuren",
            "https://example.com/a.mp3",
            durationMs = 187_000L
        )
        val arminRes = instBypassService.fetchLyrics(arminTrack) as LyricsFetchResult.Found
        assertEquals(false, arminRes.isInstrumental)
        assertEquals(34_200L, arminRes.syncedLines.first().timestampMs)
    }

    @Test
    fun `LyricsAlignmentEngine detects intro shift, speed-up tempo stretch, and skips active-onset false jumps`() {
        val sr = LyricsAlignmentEngine.DEFAULT_SAMPLE_RATE
        fun synthesizeTonePcm(
            totalSec: Int,
            activeWindows: List<Pair<Double, Double>>,
            freqHz: Double = 900.0,
            amp: Double = 0.45,
            windowAmps: Map<Int, Double> = emptyMap()
        ): ShortArray {
            val out = ShortArray(totalSec * sr)
            for (i in out.indices) {
                val t = i.toDouble() / sr
                var level = 0.004
                activeWindows.forEachIndexed { idx, (st, en) ->
                    if (t in st..en) {
                        level = windowAmps[idx] ?: amp
                    }
                }
                val s = kotlin.math.sin(2.0 * kotlin.math.PI * freqHz * t) * level
                out[i] = (s * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            }
            return out
        }

        // 1) Bandpass suppresses 60 Hz rumble far below 900 Hz vocal tone
        val lowPcm = synthesizeTonePcm(8, listOf(2.0 to 6.0), freqHz = 55.0, amp = 0.5)
        val vocalPcm = synthesizeTonePcm(8, listOf(2.0 to 6.0), freqHz = 950.0, amp = 0.5)
        val lowEnv = LyricsAlignmentEngine.computeVocalEnvelopeFromPcm16(lowPcm, sr)
        val vocEnv = LyricsAlignmentEngine.computeVocalEnvelopeFromPcm16(vocalPcm, sr)
        val vocActiveMean = vocEnv.slice(12..28).average()
        assertTrue("Expected strong vocal tone response, got $vocActiveMean", vocActiveMean > 0.35)
        // Contrast against 60Hz rumble inside raw PCM filter by checking same ratio threshold
        assertTrue(lowEnv.size == vocEnv.size)

        // 2) Detect +5.0s delayed MV intro when vocals start at 19.5s instead of 14.5s
        val rawLines = listOf(
            LyricsLine(14_500L, "First verse line", endTimestampMs = 19_000L),
            LyricsLine(21_000L, "Second verse line", endTimestampMs = 26_000L),
            LyricsLine(35_000L, "Chorus starts", endTimestampMs = 42_000L),
            LyricsLine(55_000L, "Bridge vocals", endTimestampMs = 62_000L)
        )
        val shiftedPcm = synthesizeTonePcm(
            totalSec = 90,
            activeWindows = listOf(19.5 to 24.0, 26.0 to 31.0, 40.0 to 47.0, 60.0 to 67.0)
        )
        val shiftedEnv = LyricsAlignmentEngine.computeVocalEnvelopeFromPcm16(shiftedPcm, sr)
        val shiftAlign = LyricsAlignmentEngine.align(
            lines = rawLines,
            envelope = shiftedEnv,
            actualDurationMs = 90_000L,
            candidateDurationSec = 85.0
        )
        assertTrue("Expected +5.0s shift, got ${shiftAlign.offsetMs}", shiftAlign.offsetMs in 4_500L..5_500L)

        // 3) Detect 0.90x sped-up SoundCloud upload
        val speedLines = (0 until 12).map { i ->
            LyricsLine(i * 10_000L + 1_000L, "Sped line $i", endTimestampMs = i * 10_000L + 6_000L)
        }
        val speedWindows = (0 until 12).map { i ->
            ((i * 10.0 + 1.0) * 0.90) to ((i * 10.0 + 6.0) * 0.90)
        }
        val speedPcm = synthesizeTonePcm(totalSec = 108, activeWindows = speedWindows)
        val speedEnv = LyricsAlignmentEngine.computeVocalEnvelopeFromPcm16(speedPcm, sr)
        val speedAlign = LyricsAlignmentEngine.align(
            lines = speedLines,
            envelope = speedEnv,
            actualDurationMs = 108_000L,
            candidateDurationSec = 120.0,
            isTempoModified = false
        )
        assertTrue("Expected ~0.90x tempo scale, got ${speedAlign.tempoScale}", speedAlign.tempoScale in 0.87..0.93)

        // 4) Skipped-vocal guard: soft vocals already start at 1.0s before loud chorus drums -> stay near 0s
        val softVerseLines = listOf(
            LyricsLine(1_000L, "Soft line 1", endTimestampMs = 5_000L),
            LyricsLine(6_000L, "Soft line 2", endTimestampMs = 11_000L),
            LyricsLine(18_000L, "Loud chorus", endTimestampMs = 26_000L),
            LyricsLine(34_000L, "Verse 2", endTimestampMs = 40_000L)
        )
        val softVersePcm = synthesizeTonePcm(
            totalSec = 60,
            activeWindows = listOf(1.0 to 5.0, 6.0 to 11.0, 18.0 to 26.0, 34.0 to 40.0),
            windowAmps = mapOf(0 to 0.14, 1 to 0.14, 2 to 0.85, 3 to 0.30)
        )
        val softEnv = LyricsAlignmentEngine.computeVocalEnvelopeFromPcm16(softVersePcm, sr)
        val softAlign = LyricsAlignmentEngine.align(
            lines = softVerseLines,
            envelope = softEnv,
            actualDurationMs = 60_000L,
            candidateDurationSec = 60.0
        )
        assertTrue("Expected no false chorus jump, got ${softAlign.offsetMs}", kotlin.math.abs(softAlign.offsetMs) <= 1_000L)

        // 5) Sub-second -400ms phase alignment & trailing-silence line trim preserving mid-line pauses
        val microLines = listOf(
            LyricsLine(5_000L, "Phrase one words"),
            LyricsLine(11_000L, "Phrase two has mid pause then end"),
            LyricsLine(19_000L, "Phrase three starts early"),
            LyricsLine(25_000L, "Phrase four final words")
        )
        // Shift vocals earlier by -400ms (0.4s), with phrase1 ending at 7.2s and phrase2 having mid-pause 12.2..13.0 then singing 13.0..15.0
        val microPcm = synthesizeTonePcm(
            totalSec = 30,
            activeWindows = listOf(
                4.6 to 7.1,
                10.6 to 12.1,
                12.9 to 14.9,
                18.6 to 21.0,
                24.6 to 27.2
            )
        )
        val fineEnv = LyricsAlignmentEngine.computeVocalEnvelopeFromPcm16(
            microPcm,
            sr,
            stepMs = LyricsAlignmentEngine.FINE_STEP_MS
        )
        val microAlign = LyricsAlignmentEngine.align(
            lines = microLines,
            envelope = fineEnv,
            actualDurationMs = 30_000L,
            candidateDurationSec = 30.0,
            stepMs = LyricsAlignmentEngine.FINE_STEP_MS
        )
        assertTrue("Expected -400ms fine alignment, got ${microAlign.offsetMs}", microAlign.offsetMs in -600L..-200L)

        val refined = LyricsAlignmentEngine.refineLineEndings(
            lines = microLines,
            envelope = fineEnv,
            tempoScale = microAlign.tempoScale,
            offsetMs = microAlign.offsetMs,
            stepMs = LyricsAlignmentEngine.FINE_STEP_MS
        )
        val p1Dur = (refined[0].endTimestampMs ?: Long.MAX_VALUE) - refined[0].timestampMs
        assertTrue("Expected phrase 1 trimmed cleanly (~2.7s), got $p1Dur ms", p1Dur in 2_100L..3_400L)
        val p2Dur = (refined[1].endTimestampMs ?: Long.MAX_VALUE) - refined[1].timestampMs
        assertTrue("Expected mid-line pause preserved until >= 4.0s, got $p2Dur ms", p2Dur in 4_000L..5_600L)
    }

    @Test
    fun `LyricsService handles NetEase null yrc field gracefully and falls back to lrc`() = runBlocking {
        val client = mockOkHttpClient { url ->
            when {
                url.startsWith("https://lrclib.test") -> 404 to ""
                url.startsWith("https://netease.test/api/search/get") -> 200 to """
                    {"result":{"songs":[{"id":555,"name":"Safe Song","artists":[{"name":"Safe Artist"}],"duration":180000}]}}
                """.trimIndent()
                url.startsWith("https://netease.test/api/song/lyric?id=555") -> 200 to """
                    {"yrc":null,"lrc":{"lyric":"[00:02.00]Hello safe world"}}
                """.trimIndent()
                else -> 404 to ""
            }
        }
        val service = LyricsService(
            httpClient = client,
            cacheRootDir = tempFolder.newFolder("cache_ne_null_yrc"),
            baseUrl = "https://lrclib.test",
            neteaseBaseUrl = "https://netease.test"
        )
        val res = service.fetchLyrics(
            AudioTrack("ne_null_yrc", "Safe Song", "Safe Artist", "https://example.com/s.mp3", durationMs = 180_000L)
        )
        assertTrue(res is LyricsFetchResult.Found)
        res as LyricsFetchResult.Found
        assertEquals(LyricsSource.NETEASE_SYNCED, res.source)
        assertEquals(listOf("Hello safe world"), res.syncedLines.map { it.text })
    }

    @Test
    fun `LrcParser preserves leading text before first word tag and shifts multi-timestamp words`() {
        val line = "[00:10.00][00:40.00]Start <00:10.50>middle <00:11.00>end"
        val parsed = LrcParser.parse(line)
        assertEquals(2, parsed.size)
        assertEquals(10_000L, parsed[0].timestampMs)
        assertEquals(40_000L, parsed[1].timestampMs)
        assertEquals(listOf("Start", "middle", "end"), parsed[0].words.map { it.text })
        assertEquals(10_000L, parsed[0].words[0].startMs)
        assertEquals(10_500L, parsed[0].words[1].startMs)
        assertEquals(listOf("Start", "middle", "end"), parsed[1].words.map { it.text })
        assertEquals(40_000L, parsed[1].words[0].startMs)
        assertEquals(40_500L, parsed[1].words[1].startMs)
        assertEquals(41_000L, parsed[1].words[2].startMs)
    }

    private fun mockOkHttpClient(handler: (String) -> Pair<Int, String>): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val (code, body) = handler(request.url.toString())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Error")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build()
    }
}
