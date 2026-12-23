package com.musicplayer.android.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAppearanceTest {

    @Test
    fun defaultAppearanceUsesStudioDarkAndAmber() {
        val defaults = AppearanceSettings()
        assertTrue(defaults.isDefault)
        assertFalse(defaults.isLightBackground)
        assertEquals("#111216", defaults.backgroundColor.toHexString())
        assertEquals("#E5955D", defaults.accentColor.toHexString())
    }

    @Test
    fun beigeBackgroundEnablesLightModeAndAutoSurfaceHierarchy() {
        val beige = AppearanceSettings(backgroundArgb = 0xFFEFE6D8.toInt())
        assertFalse(beige.isDefault)
        assertTrue(beige.isLightBackground)
        val (surface, card, elevated) = deriveSurfaceColors(beige.backgroundColor)
        assertTrue(card.red >= beige.backgroundColor.red)
        assertTrue(elevated.red >= card.red)
        assertTrue(surface.red <= beige.backgroundColor.red)
    }

    @Test
    fun darkBackgroundProducesElevatedTonalCards() {
        val dark = Color(0xFF111216)
        val (surface, card, elevated) = deriveSurfaceColors(dark)
        assertTrue(surface.red > dark.red)
        assertTrue(card.red > surface.red)
        assertTrue(elevated.red > card.red)
    }

    @Test
    fun identicalAndExtremeBackgroundAccentPairsMaintainReadableContrast() {
        val pairs = listOf(
            0xFFFF0000.toInt() to 0xFFFF0000.toInt(),
            0xFF111216.toInt() to 0xFF111216.toInt(),
            0xFFEFE6D8.toInt() to 0xFFEFE6D8.toInt(),
            0xFFFFFF00.toInt() to 0xFFFFFF00.toInt(),
            0xFF0055FF.toInt() to 0xFF0055FF.toInt(),
            0xFFFFFFFF.toInt() to 0xFFFFFFFF.toInt(),
            0xFF808080.toInt() to 0xFF808080.toInt(),
            0xFFFF8800.toInt() to 0xFFFF8800.toInt(),
            0xFF00AA00.toInt() to 0xFF00AA00.toInt(),
            0xFF000000.toInt() to 0xFF000000.toInt(),
            0xFFE5955D.toInt() to 0xFFE5955D.toInt()
        )
        try {
            for ((bgArgb, accentArgb) in pairs) {
                AppAppearanceStore.updateLive {
                    AppearanceSettings(
                        backgroundArgb = bgArgb,
                        accentArgb = accentArgb,
                        dynamicArtworkAccent = false
                    )
                }
                val surfaces = listOf(
                    "bg" to DarkRefTheme.BackgroundDark,
                    "card" to DarkRefTheme.SurfaceCard,
                    "elev" to DarkRefTheme.SurfaceCardElevated
                )
                for ((surfaceName, surface) in surfaces) {
                    val label = "bg=${DarkRefTheme.BackgroundDark.toHexString()} acc=${Color(accentArgb).toHexString()} on=$surfaceName"
                    assertTrue("$label TextPrimary", DarkRefTheme.contrastRatio(DarkRefTheme.TextPrimary, surface) >= 4.5f)
                    assertTrue("$label TextSecondary", DarkRefTheme.contrastRatio(DarkRefTheme.TextSecondary, surface) >= 3.5f)
                    assertTrue("$label TextMuted", DarkRefTheme.contrastRatio(DarkRefTheme.TextMuted, surface) >= 3.0f)
                    assertTrue("$label AccentAmber", DarkRefTheme.contrastRatio(DarkRefTheme.AccentAmber, surface) >= 3.5f)
                    assertTrue("$label AccentPink", DarkRefTheme.contrastRatio(DarkRefTheme.AccentPink, surface) >= 3.2f)
                    assertTrue("$label AccentCyan", DarkRefTheme.contrastRatio(DarkRefTheme.AccentCyan, surface) >= 3.2f)
                }
                val pairLabel = "bg=${DarkRefTheme.BackgroundDark.toHexString()} acc=${Color(accentArgb).toHexString()}"
                assertTrue("$pairLabel OnAccent", DarkRefTheme.contrastRatio(DarkRefTheme.OnAccent, DarkRefTheme.AccentAmber) >= 3.5f)
                assertTrue("$pairLabel PrimaryCtaFg", DarkRefTheme.contrastRatio(DarkRefTheme.PrimaryCtaFg, DarkRefTheme.PrimaryCtaBg) >= 4.5f)
            }
        } finally {
            AppAppearanceStore.updateLive { AppearanceSettings() }
        }
    }

    @Test
    fun pureWhiteBackgroundProducesDistinctVisibleCards() {
        val white = Color(0xFFFFFFFF)
        try {
            AppAppearanceStore.updateLive {
                AppearanceSettings(backgroundArgb = 0xFFFFFFFF.toInt(), accentArgb = 0xFFFFFFFF.toInt())
            }
            val (_, card, elevated) = deriveSurfaceColors(white)
            assertTrue("card must differ from pure white", card != white)
            assertTrue("elevated must differ from card", elevated != card)
            assertTrue(DarkRefTheme.contrastRatio(DarkRefTheme.TextPrimary, white) >= 4.5f)
            assertTrue(DarkRefTheme.contrastRatio(DarkRefTheme.TextPrimary, card) >= 4.5f)
            assertTrue(DarkRefTheme.contrastRatio(DarkRefTheme.TextPrimary, elevated) >= 4.5f)
        } finally {
            AppAppearanceStore.updateLive { AppearanceSettings() }
        }
    }

    @Test
    fun formatTrackDurationFormatsMinutesAndHoursWithUsLocale() {
        assertEquals("00:00", com.musicplayer.android.ui.components.formatTrackDuration(0L))
        assertEquals("01:05", com.musicplayer.android.ui.components.formatTrackDuration(65_000L))
        assertEquals("1:01:01", com.musicplayer.android.ui.components.formatTrackDuration(3_661_000L))
    }
}
