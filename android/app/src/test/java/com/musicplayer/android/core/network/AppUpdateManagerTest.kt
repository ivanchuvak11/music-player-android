package com.musicplayer.android.core.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun isNewerVersionComparesSemverCorrectly() {
        assertTrue(AppUpdateManager.isNewerVersion("1.2", "1.1"))
        assertTrue(AppUpdateManager.isNewerVersion("1.1.1", "1.1"))
        assertTrue(AppUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(AppUpdateManager.isNewerVersion("1.1", "1.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.9", "1.1"))
        assertFalse(AppUpdateManager.isNewerVersion("", "1.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.1-beta.1", "1.1"))
        assertTrue(AppUpdateManager.isNewerVersion("1.2", "1.2-rc.1"))
        assertTrue(AppUpdateManager.isNewerVersion("1.2-rc.2", "1.2-rc.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.2-rc.1", "1.2-rc.2"))
    }
}
