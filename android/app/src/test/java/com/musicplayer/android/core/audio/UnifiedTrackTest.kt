package com.musicplayer.android.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedTrackTest {

    private val baseUrl = "http://89.168.123.71:5116"
    private val baseUrlWithSlash = "http://89.168.123.71:5116/"

    @Test
    fun soundCloudRelativeApiPath_regression_resolvesToFullBackendUrlAndNotLocal() {
        val track = UnifiedTrack(
            source = TrackSource.SOUNDCLOUD,
            externalId = "2276095040",
            title = "Test Track",
            artist = "Test Artist",
            streamUrl = "/api/soundcloud/tracks/2276095040/stream"
        )

        val resolved = track.resolveStreamUrl(baseUrl)
        val audioTrack = track.toAudioTrack(baseUrl)

        assertEquals("http://89.168.123.71:5116/api/soundcloud/tracks/2276095040/stream", resolved)
        assertEquals(resolved, audioTrack.audioUrl)
        assertFalse(audioTrack.isLocal)
    }

    @Test
    fun soundCloudNullStreamUrl_buildsBackendUrlFromExternalId() {
        val track = UnifiedTrack(
            source = TrackSource.SOUNDCLOUD,
            externalId = "2276095040",
            title = "Null Stream",
            artist = "Artist",
            streamUrl = null
        )

        val audioTrack = track.toAudioTrack(baseUrl)

        assertEquals("http://89.168.123.71:5116/api/soundcloud/tracks/2276095040/stream", audioTrack.audioUrl)
        assertFalse(audioTrack.isLocal)
    }

    @Test
    fun backendUrlWithTrailingSlash_doesNotProduceDoubleSlash() {
        val track = UnifiedTrack(
            source = TrackSource.SOUNDCLOUD,
            externalId = "2276095040",
            title = "Trailing Slash",
            artist = "Artist",
            streamUrl = "/api/soundcloud/tracks/2276095040/stream"
        )

        val resolved = track.resolveStreamUrl(baseUrlWithSlash)

        assertEquals("http://89.168.123.71:5116/api/soundcloud/tracks/2276095040/stream", resolved)
        assertFalse(resolved.replace("http://", "").contains("//"))
    }

    @Test
    fun localFilePath_remainsUnchangedAndIsLocalTrue() {
        val localPath = "/storage/emulated/0/Music/song.mp3"
        val track = UnifiedTrack(
            source = TrackSource.LOCAL,
            externalId = "local_1",
            title = "Local Song",
            artist = "Local Artist",
            streamUrl = localPath
        )

        val audioTrack = track.toAudioTrack(baseUrl)

        assertEquals(localPath, audioTrack.audioUrl)
        assertTrue(audioTrack.isLocal)
    }

    @Test
    fun localContentUri_remainsUnchangedAndIsLocalTrue() {
        val contentUri = "content://media/external/audio/media/42"
        val track = UnifiedTrack(
            source = TrackSource.LOCAL,
            externalId = "local_42",
            title = "Content Song",
            artist = "Local Artist",
            streamUrl = contentUri
        )

        val audioTrack = track.toAudioTrack(baseUrl)

        assertEquals(contentUri, audioTrack.audioUrl)
        assertTrue(audioTrack.isLocal)
    }

    @Test
    fun localFileUri_remainsUnchangedAndIsLocalTrue() {
        val fileUri = "file:///storage/emulated/0/Music/song.mp3"
        val track = UnifiedTrack(
            source = TrackSource.LOCAL,
            externalId = "local_file",
            title = "File URI Song",
            artist = "Local Artist",
            streamUrl = fileUri
        )

        val audioTrack = track.toAudioTrack(baseUrl)

        assertEquals(fileUri, audioTrack.audioUrl)
        assertTrue(audioTrack.isLocal)
    }

    @Test
    fun directHttpsUrl_isPreservedAndNotLocal() {
        val directUrl = "https://cdn.example.com/audio/track123.mp3"
        val track = UnifiedTrack(
            source = TrackSource.JAMENDO,
            externalId = "123",
            title = "Direct Track",
            artist = "CDN Artist",
            streamUrl = directUrl
        )

        val audioTrack = track.toAudioTrack(baseUrl)

        assertEquals(directUrl, audioTrack.audioUrl)
        assertFalse(audioTrack.isLocal)
    }

    @Test
    fun otherOnlineSourcesWithRelativeApiPath_resolveAgainstBackendBaseUrl() {
        val audius = UnifiedTrack(
            source = TrackSource.AUDIUS,
            externalId = "a1",
            title = "Audius Track",
            artist = "Artist",
            streamUrl = "/api/audius/tracks/a1/stream"
        ).toAudioTrack(baseUrlWithSlash)

        val jamendo = UnifiedTrack(
            source = TrackSource.JAMENDO,
            externalId = "j1",
            title = "Jamendo Track",
            artist = "Artist",
            streamUrl = "/api/jamendo/tracks/j1/stream"
        ).toAudioTrack(baseUrlWithSlash)

        val youtube = UnifiedTrack(
            source = TrackSource.YOUTUBE,
            externalId = "y1",
            title = "YouTube Track",
            artist = "Artist",
            streamUrl = "/api/youtube/tracks/y1/stream"
        ).toAudioTrack(baseUrlWithSlash)

        assertEquals("http://89.168.123.71:5116/api/audius/tracks/a1/stream", audius.audioUrl)
        assertFalse(audius.isLocal)

        assertEquals("http://89.168.123.71:5116/api/jamendo/tracks/j1/stream", jamendo.audioUrl)
        assertFalse(jamendo.isLocal)

        assertEquals("http://89.168.123.71:5116/api/youtube/tracks/y1/stream", youtube.audioUrl)
        assertFalse(youtube.isLocal)
    }
}
