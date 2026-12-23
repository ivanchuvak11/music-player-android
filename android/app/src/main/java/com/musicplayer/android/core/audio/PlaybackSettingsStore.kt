package com.musicplayer.android.core.audio

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class PlaybackPreferences(
    val btAutoPause: Boolean = true,
    val btAutoResume: Boolean = false,
    val volumeNormalization: Boolean = false
)

object PlaybackSettingsStore {
    private const val PREFS_NAME = "music_player_playback_prefs"
    private const val KEY_BT_AUTO_PAUSE = "bt_auto_pause"
    private const val KEY_BT_AUTO_RESUME = "bt_auto_resume"
    private const val KEY_VOLUME_NORM = "volume_normalization"
    const val NORMALIZATION_GAIN_MB = 350

    @Volatile
    private var initialized = false

    var prefsState by mutableStateOf(PlaybackPreferences())
        private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefsState = PlaybackPreferences(
                btAutoPause = sp.getBoolean(KEY_BT_AUTO_PAUSE, true),
                btAutoResume = sp.getBoolean(KEY_BT_AUTO_RESUME, false),
                volumeNormalization = sp.getBoolean(KEY_VOLUME_NORM, false)
            )
            initialized = true
        }
    }

    fun setBtAutoPause(context: Context, enabled: Boolean) {
        init(context)
        prefsState = prefsState.copy(btAutoPause = enabled)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BT_AUTO_PAUSE, enabled).apply()
    }

    fun setBtAutoResume(context: Context, enabled: Boolean) {
        init(context)
        prefsState = prefsState.copy(btAutoResume = enabled)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BT_AUTO_RESUME, enabled).apply()
    }

    fun setVolumeNormalization(context: Context, enabled: Boolean) {
        init(context)
        prefsState = prefsState.copy(volumeNormalization = enabled)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_VOLUME_NORM, enabled).apply()
        val gain = if (enabled) NORMALIZATION_GAIN_MB else 0
        if (enabled && !AudioEffectsManager.effectsState.value.isEnabled) {
            AudioEffectsManager.setEnabled(true, context)
        }
        AudioEffectsManager.setLoudnessEnhancerGain(gain, context)
    }

    internal fun syncVolumeNormalizationFlag(context: Context, enabled: Boolean) {
        init(context)
        if (prefsState.volumeNormalization != enabled) {
            prefsState = prefsState.copy(volumeNormalization = enabled)
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_VOLUME_NORM, enabled).apply()
        }
    }
}
