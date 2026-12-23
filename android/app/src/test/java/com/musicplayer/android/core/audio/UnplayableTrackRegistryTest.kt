package com.musicplayer.android.core.audio

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UnplayableTrackRegistryTest {

    @Before
    fun setUp() {
        UnplayableTrackRegistry.clearAllForTests()
    }

    @After
    fun tearDown() {
        UnplayableTrackRegistry.clearAllForTests()
    }

    @Test
    fun markUnplayable_normalizesYouTubePrefixAllowsLocalAndIgnoresRadio() {
        UnplayableTrackRegistry.markUnplayable("youtube_abc123")
        assertTrue(UnplayableTrackRegistry.isUnplayable("youtube_abc123"))
        assertTrue(UnplayableTrackRegistry.isUnplayable("abc123"))

        UnplayableTrackRegistry.markUnplayable("local_42")
        UnplayableTrackRegistry.markUnplayable("radio_hitfm")
        assertTrue(UnplayableTrackRegistry.isUnplayable("local_42"))
        assertFalse(UnplayableTrackRegistry.isUnplayable("radio_hitfm"))

        UnplayableTrackRegistry.clearIfPlayable("youtube_abc123")
        assertFalse(UnplayableTrackRegistry.isUnplayable("youtube_abc123"))
        assertFalse(UnplayableTrackRegistry.isUnplayable("abc123"))
    }

    @Test
    fun isUnavailablePlaceholderTitle_detectsRemovedAndPrivatePlaceholders() {
        assertTrue(UnplayableTrackRegistry.isUnavailablePlaceholderTitle("[Deleted video]"))
        assertTrue(UnplayableTrackRegistry.isUnavailablePlaceholderTitle("[Private video]"))
        assertTrue(UnplayableTrackRegistry.isUnavailablePlaceholderTitle("  unavailable video "))
        assertTrue(UnplayableTrackRegistry.isUnavailablePlaceholderTitle("   "))
        assertFalse(UnplayableTrackRegistry.isUnavailablePlaceholderTitle("Подих вітру"))
    }

    @Test
    fun isTrackDisplayable_filtersBlankPlaceholderAndMarkedTracks() {
        val validYt = AudioTrack(
            id = "youtube_ok1",
            title = "Подих вітру",
            artist = "Alena Omargalieva",
            audioUrl = ""
        )
        assertTrue(UnplayableTrackRegistry.isTrackDisplayable(validYt))

        UnplayableTrackRegistry.markUnplayable(validYt.id)
        assertFalse(UnplayableTrackRegistry.isTrackDisplayable(validYt))

        val deletedTitle = AudioTrack(
            id = "youtube_del1",
            title = "[Deleted video]",
            artist = "Unknown",
            audioUrl = "https://www.youtube.com/watch?v=del1"
        )
        assertFalse(UnplayableTrackRegistry.isTrackDisplayable(deletedTitle))

        val blankUrlGeneric = AudioTrack(
            id = "jamendo_99",
            title = "Track",
            artist = "Artist",
            audioUrl = ""
        )
        assertFalse(UnplayableTrackRegistry.isTrackDisplayable(blankUrlGeneric))

        val validLocal = AudioTrack(
            id = "local_7",
            title = "Song",
            artist = "Artist",
            audioUrl = "content://media/external/audio/media/7",
            isLocal = true
        )
        assertTrue(UnplayableTrackRegistry.isTrackDisplayable(validLocal))
    }
}
