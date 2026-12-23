package com.musicplayer.android.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

const val LIGHT_MODE_LUMINANCE_THRESHOLD = 0.183f

data class ColorSwatch(
    val label: String,
    val argb: Int
)

data class AppearanceSettings(
    val accentArgb: Int = DEFAULT_ACCENT_ARGB,
    val backgroundArgb: Int = DEFAULT_BACKGROUND_ARGB,
    val dynamicArtworkAccent: Boolean = false
) {
    val accentColor: Color
        get() = Color(accentArgb)

    val backgroundColor: Color
        get() = Color(backgroundArgb)

    val isLightBackground: Boolean
        get() = backgroundColor.luminance() > LIGHT_MODE_LUMINANCE_THRESHOLD

    val isDefault: Boolean
        get() = accentArgb == DEFAULT_ACCENT_ARGB &&
            backgroundArgb == DEFAULT_BACKGROUND_ARGB &&
            !dynamicArtworkAccent

    companion object {
        const val DEFAULT_ACCENT_ARGB: Int = 0xFFE5955D.toInt()
        const val DEFAULT_BACKGROUND_ARGB: Int = 0xFF111216.toInt()

        val backgroundPresets: List<ColorSwatch> = listOf(
            ColorSwatch("Графіт", 0xFF111216.toInt()),
            ColorSwatch("Глибокий", 0xFF090A0D.toInt()),
            ColorSwatch("Бежевий", 0xFFEFE6D8.toInt()),
            ColorSwatch("Кава", 0xFF1C1714.toInt()),
            ColorSwatch("Океан", 0xFF0F1722.toInt()),
            ColorSwatch("Ліс", 0xFF111B16.toInt())
        )

        val accentPresets: List<ColorSwatch> = listOf(
            ColorSwatch("Бурштин", 0xFFE5955D.toInt()),
            ColorSwatch("Карамель", 0xFFB07244.toInt()),
            ColorSwatch("Смарагд", 0xFF4CA88B.toInt()),
            ColorSwatch("Кобальт", 0xFF5B8DEF.toInt()),
            ColorSwatch("Рубін", 0xFFD9626B.toInt()),
            ColorSwatch("Лаванда", 0xFF9B7DF2.toInt())
        )
    }
}

fun Color.toHexString(): String {
    val rgb = this.toArgb() and 0xFFFFFF
    return "#%06X".format(rgb)
}

fun deriveSurfaceColors(background: Color): Triple<Color, Color, Color> {
    val lum = background.luminance()
    return when {
        lum > 0.92f -> {
            val surface = lerp(background, Color(0xFF1B1917), 0.04f)
            val card = lerp(background, Color(0xFF1B1917), 0.08f)
            val elevated = lerp(background, Color(0xFF1B1917), 0.14f)
            Triple(surface, card, elevated)
        }
        lum > LIGHT_MODE_LUMINANCE_THRESHOLD -> {
            val surface = lerp(background, Color(0xFF1B1917), 0.03f)
            val card = lerp(background, Color(0xFFFFFFFF), 0.48f)
            val elevated = lerp(background, Color(0xFFFFFFFF), 0.72f)
            Triple(surface, card, elevated)
        }
        lum <= 0.08f -> {
            val surface = lerp(background, Color(0xFFF3EFE6), 0.035f)
            val card = lerp(background, Color(0xFFF3EFE6), 0.07f)
            val elevated = lerp(background, Color(0xFFF3EFE6), 0.115f)
            Triple(surface, card, elevated)
        }
        else -> {
            // Mid-luminance saturated colors: darken cards so UI separates crisply
            val surface = lerp(background, Color(0xFF111216), 0.16f)
            val card = lerp(background, Color(0xFF111216), 0.24f)
            val elevated = lerp(background, Color(0xFF111216), 0.32f)
            Triple(surface, card, elevated)
        }
    }
}

object AppAppearanceStore {
    private const val PREFS_NAME = "music_player_appearance"
    private const val KEY_ACCENT_ARGB = "accent_argb"
    private const val KEY_BG_ARGB = "background_argb"
    private const val KEY_DYNAMIC_ARTWORK = "dynamic_artwork_accent"

    @Volatile
    private var initialized = false

    var settings by mutableStateOf(AppearanceSettings())
        private set

    var dynamicPalette by mutableStateOf<ArtworkPalette?>(null)
        private set

    val effectiveBackgroundColor: Color
        get() {
            val s = settings
            val dyn = dynamicPalette
            return if (s.dynamicArtworkAccent && dyn != null) Color(dyn.backgroundArgb) else s.backgroundColor
        }

    val effectiveAccentColor: Color
        get() {
            val s = settings
            val dyn = dynamicPalette
            return if (s.dynamicArtworkAccent && dyn != null) Color(dyn.accentArgb) else s.accentColor
        }

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            settings = AppearanceSettings(
                accentArgb = prefs.getInt(KEY_ACCENT_ARGB, AppearanceSettings.DEFAULT_ACCENT_ARGB),
                backgroundArgb = prefs.getInt(KEY_BG_ARGB, AppearanceSettings.DEFAULT_BACKGROUND_ARGB),
                dynamicArtworkAccent = prefs.getBoolean(KEY_DYNAMIC_ARTWORK, false)
            )
            initialized = true
        }
    }

    /** Updates in-memory state immediately for 60/120fps live preview without disk I/O. */
    fun updateLive(transform: (AppearanceSettings) -> AppearanceSettings) {
        val next = transform(settings)
        if (next != settings) {
            settings = next
        }
    }

    fun persistCurrent(context: Context) {
        persist(context, settings)
    }

    fun update(context: Context, transform: (AppearanceSettings) -> AppearanceSettings) {
        val next = transform(settings)
        if (next == settings) return
        settings = next
        persist(context, next)
    }

    fun applyDynamicPalette(palette: ArtworkPalette?) {
        if (dynamicPalette != palette) {
            dynamicPalette = palette
        }
    }

    fun reset(context: Context) {
        val defaults = AppearanceSettings()
        settings = defaults
        dynamicPalette = null
        persist(context, defaults)
    }

    private fun persist(context: Context, value: AppearanceSettings) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_ACCENT_ARGB, value.accentArgb)
            .putInt(KEY_BG_ARGB, value.backgroundArgb)
            .putBoolean(KEY_DYNAMIC_ARTWORK, value.dynamicArtworkAccent)
            .apply()
        runCatching {
            com.musicplayer.android.ui.widget.MusicWidgetProvider.refreshTheme(context)
        }
    }
}
