package com.musicplayer.android.ui

import com.musicplayer.android.ui.screens.FM_MAX_MHZ
import com.musicplayer.android.ui.screens.FM_MIN_MHZ
import com.musicplayer.android.ui.screens.formatFmFrequencyForStation
import com.musicplayer.android.ui.screens.formatFmMhz
import com.musicplayer.android.ui.screens.fractionToFmMhz
import com.musicplayer.android.ui.screens.fractionToStationIndex
import com.musicplayer.android.ui.screens.stationIndexToFraction
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioTunerMathTest {

    @Test
    fun stationIndexToFraction_handlesSingleEmptyAndBounds() {
        assertEquals(0f, stationIndexToFraction(0, 0), 0.0001f)
        assertEquals(0f, stationIndexToFraction(0, 1), 0.0001f)
        assertEquals(0f, stationIndexToFraction(0, 9), 0.0001f)
        assertEquals(0.5f, stationIndexToFraction(4, 9), 0.0001f)
        assertEquals(1f, stationIndexToFraction(8, 9), 0.0001f)
        assertEquals(1f, stationIndexToFraction(99, 9), 0.0001f)
        assertEquals(0f, stationIndexToFraction(-3, 9), 0.0001f)
    }

    @Test
    fun fractionToStationIndex_roundsAndClampsAccurately() {
        assertEquals(0, fractionToStationIndex(0.5f, 0))
        assertEquals(0, fractionToStationIndex(0.5f, 1))
        assertEquals(0, fractionToStationIndex(-0.2f, 9))
        assertEquals(8, fractionToStationIndex(1.5f, 9))
        assertEquals(4, fractionToStationIndex(0.5f, 9))
        assertEquals(1, fractionToStationIndex(0.12f, 9))
        assertEquals(7, fractionToStationIndex(0.88f, 9))
    }

    @Test
    fun roundTripStationIndexToFractionAndBack_isExactForEveryStation() {
        for (count in 1..20) {
            for (idx in 0 until count) {
                val frac = stationIndexToFraction(idx, count)
                assertEquals(idx, fractionToStationIndex(frac, count))
            }
        }
    }

    @Test
    fun fmFrequencyFormatting_formatsMinMidMaxDeterministically() {
        assertEquals(FM_MIN_MHZ, fractionToFmMhz(-1f), 0.0001f)
        assertEquals(FM_MAX_MHZ, fractionToFmMhz(2f), 0.0001f)
        assertEquals("88.4 FM", formatFmMhz(FM_MIN_MHZ))
        assertEquals("98.0 FM", formatFmMhz(fractionToFmMhz(0.5f)))
        assertEquals("107.6 FM", formatFmMhz(FM_MAX_MHZ))
        assertEquals("88.4 FM", formatFmFrequencyForStation(0, 9))
        assertEquals("98.0 FM", formatFmFrequencyForStation(4, 9))
        assertEquals("107.6 FM", formatFmFrequencyForStation(8, 9))
    }
}
