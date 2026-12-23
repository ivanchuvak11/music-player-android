package com.musicplayer.android.core.audio

import com.musicplayer.android.core.database.CachedTrackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrackDownloadManagerTest {

    @Test
    fun buildSafeTrackFileName_sanitizesForbiddenChars() {
        val name = TrackDownloadManager.buildSafeTrackFileName(
            artist = "Artist: A/B",
            title = "Song? *Live*",
            fallbackId = "youtube_123"
        )
        assertEquals("Artist_ A_B - Song_ _Live_.mp3", name)
    }

    @Test
    fun doesCachedEntityMatchLocalTrack_matchesFileNameAndCleansUpDiskFile() {
        val tempFile = File.createTempFile("Artist - Track One", ".mp3")
        try {
            tempFile.writeBytes(ByteArray(52_000))
            val entity = CachedTrackEntity(
                id = "youtube_abc123",
                title = "Track One",
                artist = "Artist",
                localFilePath = tempFile.absolutePath,
                originalUrl = "https://youtube.com/watch?v=abc123",
                artworkUrl = null,
                durationMs = 210_000L,
                cachedAtTimestamp = 1_000L
            )
            val scannedLocal = AudioTrack(
                id = "local_77",
                title = "Track One",
                artist = "Artist",
                audioUrl = "content://media/external/audio/media/77",
                artworkUrl = null,
                durationMs = 210_000L,
                isLocal = true,
                isLiveStream = false
            )
            val unrelatedLocal = AudioTrack(
                id = "local_88",
                title = "Other Track",
                artist = "Other Artist",
                audioUrl = "content://media/external/audio/media/88",
                artworkUrl = null,
                durationMs = 180_000L,
                isLocal = true,
                isLiveStream = false
            )

            assertTrue(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, scannedLocal))
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, unrelatedLocal))

            val metadataOnly = entity.copy(localFilePath = null)
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(metadataOnly, scannedLocal))

            assertTrue(TrackDownloadManager.deleteDownloadedTrack(tempFile.absolutePath))
            assertFalse(tempFile.exists())
            assertFalse(TrackDownloadManager.deleteDownloadedTrack(tempFile.absolutePath))
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    @Test
    fun embedId3MetadataAndCoverIfMp3_writesValidTagAndSkipsNonMp3Containers() {
        val mp3File = File.createTempFile("sample_audio", ".mp3")
        val m4aFile = File.createTempFile("sample_audio", ".m4a")
        val webmFile = File.createTempFile("sample_audio", ".webm")
        try {
            // Fake MP3 starting with MPEG frame sync FF FB
            val mp3Payload = ByteArray(1024) { if (it == 0) 0xFF.toByte() else if (it == 1) 0xFB.toByte() else 0x11 }
            mp3File.writeBytes(mp3Payload)

            val fakeJpeg = ByteArray(700) { idx ->
                when (idx) {
                    0 -> 0xFF.toByte()
                    1 -> 0xD8.toByte()
                    else -> (idx and 0x7F).toByte()
                }
            }
            val embedded = TrackDownloadManager.embedId3MetadataAndCoverIfMp3(
                audioFile = mp3File,
                title = "Подих вітру",
                artist = "Alena Omargalieva",
                jpegBytes = fakeJpeg
            )
            assertTrue("Expected ID3v2.3 embed to succeed for MP3", embedded)
            val resultBytes = mp3File.readBytes()
            assertEquals('I'.code.toByte(), resultBytes[0])
            assertEquals('D'.code.toByte(), resultBytes[1])
            assertEquals('3'.code.toByte(), resultBytes[2])
            assertEquals(0x03.toByte(), resultBytes[3]) // ID3v2.3
            val asAscii = String(resultBytes, Charsets.ISO_8859_1)
            assertTrue("TIT2 frame missing", asAscii.contains("TIT2"))
            assertTrue("TPE1 frame missing", asAscii.contains("TPE1"))
            assertTrue("APIC frame missing", asAscii.contains("APIC"))
            assertTrue("image/jpeg mime missing", asAscii.contains("image/jpeg"))

            // M4A (ftyp at offset 4) must be skipped untouched
            val m4aBytes = byteArrayOf(
                0x00, 0x00, 0x00, 0x18,
                'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte(),
                0x00, 0x00, 0x00, 0x00
            )
            m4aFile.writeBytes(m4aBytes)
            assertFalse(TrackDownloadManager.embedId3MetadataAndCoverIfMp3(m4aFile, "T", "A", fakeJpeg))
            assertTrue(m4aFile.readBytes().contentEquals(m4aBytes))

            // WebM (1A 45 DF A3) must be skipped untouched
            val webmBytes = byteArrayOf(
                0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(),
                0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02
            )
            webmFile.writeBytes(webmBytes)
            assertFalse(TrackDownloadManager.embedId3MetadataAndCoverIfMp3(webmFile, "T", "A", fakeJpeg))
            assertTrue(webmFile.readBytes().contentEquals(webmBytes))
        } finally {
            mp3File.delete()
            m4aFile.delete()
            webmFile.delete()
        }
    }

    @Test
    fun enrichLocalTrackWithCachedArtwork_preservesOfflineCoverForMatchedLocalTrack() {
        val tempAudio = File.createTempFile("Artist - Cover Song", ".mp3")
        val tempCover = File.createTempFile("cover_song", ".jpg")
        try {
            tempAudio.writeBytes(ByteArray(52_000))
            tempCover.writeBytes(ByteArray(1_200))
            val coverUri = tempCover.toURI().toString()

            val cached = CachedTrackEntity(
                id = "youtube_xyz789",
                title = "Cover Song",
                artist = "Artist",
                localFilePath = tempAudio.absolutePath,
                originalUrl = "https://youtube.com/watch?v=xyz789",
                artworkUrl = coverUri,
                durationMs = 195_000L,
                cachedAtTimestamp = 2_000L
            )
            val localFromMediaStore = AudioTrack(
                id = "local_42",
                title = "Cover Song",
                artist = "Artist",
                audioUrl = "content://media/external/audio/media/42",
                artworkUrl = "content://media/external/audio/media/42",
                durationMs = 195_000L,
                isLocal = true
            )

            val (enriched, isDownloaded) = TrackDownloadManager.enrichLocalTrackWithCachedArtwork(
                localFromMediaStore,
                listOf(cached)
            )
            assertTrue(isDownloaded)
            assertEquals(coverUri, enriched.artworkUrl)
        } finally {
            tempAudio.delete()
            tempCover.delete()
        }
    }

    @Test
    fun detectAudioContainer_identifiesAllSupportedFormats() {
        val dir = java.nio.file.Files.createTempDirectory("container_test").toFile()
        try {
            fun check(bytes: ByteArray, expectedMime: String, expectedExt: String) {
                val f = File(dir, "sample_${expectedExt.removePrefix(".")}")
                f.writeBytes(bytes + ByteArray(16))
                assertEquals(expectedMime to expectedExt, TrackDownloadManager.detectAudioContainer(f))
            }

            check(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()), "audio/mp4", ".m4a")
            check(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0), "audio/webm", ".webm")
            check(byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 0, 0, 0), "audio/ogg", ".ogg")
            check(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0, 0, 0), "audio/flac", ".flac")
            check(byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(), 0, 0, 0, 0), "audio/wav", ".wav")
            check(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64, 0, 0, 0, 0), "audio/mpeg", ".mp3")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun localAudioScanner_filtersOnlyVoiceNotesAndSystemFolders() {
        assertFalse(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Music/A voice in the dark.mp3", "A voice in the dark.mp3"))
        assertFalse(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Music/Broken Record.mp3", "Broken Record.mp3"))
        assertFalse(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Music/False Alarm.mp3", "False Alarm.mp3"))
        assertFalse(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Download/Telegram/Cool Track.mp3", "Cool Track.mp3"))

        assertTrue(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/WhatsApp/Media/WhatsApp Voice Notes/PTT-20260101.opus", "PTT-20260101.opus"))
        assertTrue(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Recordings/interview.m4a", "interview.m4a"))
        assertTrue(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Notifications/ping.ogg", "ping.ogg"))
        assertTrue(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Ringtones/classic.mp3", "classic.mp3"))
        assertTrue(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Android/media/org.telegram.messenger/Telegram/Telegram Audio/AUDIO_123.ogg", "AUDIO_123.ogg"))
        assertTrue(LocalAudioScanner.isVoiceNoteOrSystemAudio("/storage/emulated/0/Music/PTT-20260202-WA0001.opus", "PTT-20260202-WA0001.opus"))
    }

    @Test
    fun buildExactLocalCopyKey_distinguishesDifferentFileSizes() {
        val original = LocalAudioScanner.buildExactLocalCopyKey("Подих вітру", 180_000L, 4_200_000L)
        val exactCopy = LocalAudioScanner.buildExactLocalCopyKey("  подих вітру ", 180_000L, 4_200_000L)
        val bassBoosted = LocalAudioScanner.buildExactLocalCopyKey("Подих вітру", 180_000L, 4_285_000L)
        assertEquals(original, exactCopy)
        assertFalse(original == bassBoosted)
    }

    @Test
    fun doesCachedEntityMatchLocalTrack_matchesExportedVariantsButKeepsDifferentVersions() {
        val tempFile = File.createTempFile("Artist_Song_match", ".mp3")
        try {
            tempFile.writeBytes(ByteArray(60_000))
            val entity = CachedTrackEntity(
                id = "youtube_abc123",
                title = "Song",
                artist = "Artist",
                localFilePath = tempFile.absolutePath,
                originalUrl = "https://www.youtube.com/watch?v=abc123",
                artworkUrl = null,
                durationMs = 180_000L,
                cachedAtTimestamp = 0L
            )

            // Same base filename with different extension (.m4a) and close duration
            val diffExtTrack = AudioTrack(
                id = "local_1",
                title = tempFile.nameWithoutExtension,
                artist = "<unknown>",
                audioUrl = "content://media/external/audio/media/1",
                durationMs = 181_500L,
                isLocal = true
            )
            assertTrue(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, diffExtTrack))

            // Same title with <unknown> artist and close duration
            val unknownArtistTrack = AudioTrack(
                id = "local_2",
                title = "Song",
                artist = "<unknown>",
                audioUrl = "content://media/external/audio/media/2",
                durationMs = 179_000L,
                isLocal = true
            )
            assertTrue(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, unknownArtistTrack))

            // Bass boosted version with different title or duration > 2.5s must NOT match
            val bassBoostedTitle = AudioTrack(
                id = "local_3",
                title = "Song (Bass Boosted)",
                artist = "Artist",
                audioUrl = "content://media/external/audio/media/3",
                durationMs = 180_000L,
                isLocal = true
            )
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, bassBoostedTitle))

            val differentDuration = AudioTrack(
                id = "local_4",
                title = "Song",
                artist = "Artist",
                audioUrl = "content://media/external/audio/media/4",
                durationMs = 188_000L,
                isLocal = true
            )
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, differentDuration))
        } finally {
            tempFile.delete()
        }
    }
}
