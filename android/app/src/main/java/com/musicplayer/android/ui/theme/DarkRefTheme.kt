package com.musicplayer.android.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

object DarkRefTheme {
    private val DeepDarkInk = Color(0xFF0A0908)
    private val DarkInk = Color(0xFF141210)
    private val LightInk = Color(0xFFFAF7F2)

    val isLightMode: Boolean
        get() = BackgroundDark.luminance() > LIGHT_MODE_LUMINANCE_THRESHOLD

    // Reactive background & tonal surface hierarchy (supports manual colors & full artwork palette)
    val BackgroundDark: Color
        get() = AppAppearanceStore.effectiveBackgroundColor

    val SurfaceDark: Color
        get() = deriveSurfaceColors(BackgroundDark).first

    val SurfaceCard: Color
        get() = deriveSurfaceColors(BackgroundDark).second

    val SurfaceCardElevated: Color
        get() = deriveSurfaceColors(BackgroundDark).third

    internal fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }

    private fun bestInkOn(bg: Color): Color {
        return if (contrastRatio(DarkInk, bg) >= contrastRatio(LightInk, bg)) DarkInk else LightInk
    }

    private fun minContrastAcrossSurfaces(fg: Color, surfaces: List<Color>): Float {
        return surfaces.minOf { contrastRatio(fg, it) }
    }

    private fun ensureContrastOnSurfaces(raw: Color, minRatio: Float): Color {
        val bg = BackgroundDark
        val (_, card, elevated) = deriveSurfaceColors(bg)
        val surfaces = listOf(bg, card, elevated)
        if (minContrastAcrossSurfaces(raw, surfaces) >= minRatio) return raw
        val lightTarget = if (minContrastAcrossSurfaces(LightInk, surfaces) >= minRatio) LightInk else Color.White
        val darkTarget = if (minContrastAcrossSurfaces(DarkInk, surfaces) >= minRatio) DarkInk else DeepDarkInk
        val preferredTarget = if (isLightMode) darkTarget else lightTarget
        val target = when {
            minContrastAcrossSurfaces(preferredTarget, surfaces) >= minRatio -> preferredTarget
            minContrastAcrossSurfaces(darkTarget, surfaces) >= minContrastAcrossSurfaces(Color.White, surfaces) -> darkTarget
            else -> Color.White
        }
        var fraction = 0.16f
        while (fraction <= 0.96f) {
            val candidate = lerp(raw, target, fraction)
            if (minContrastAcrossSurfaces(candidate, surfaces) >= minRatio) return candidate
            fraction += 0.10f
        }
        return target
    }

    // Ink hierarchy with automatic WCAG contrast protection across Background, SurfaceCard & SurfaceCardElevated
    val TextPrimary: Color
        get() = ensureContrastOnSurfaces(
            if (isLightMode) Color(0xFF1B1917) else Color(0xFFF3EFE6),
            4.5f
        )

    val TextSecondary: Color
        get() = ensureContrastOnSurfaces(
            if (isLightMode) Color(0xFF5D564E) else Color(0xFFA09E97),
            3.5f
        )

    val TextMuted: Color
        get() = ensureContrastOnSurfaces(
            if (isLightMode) Color(0xFF8B8378) else Color(0xFF6C6B66),
            3.0f
        )

    // Hairline borders & subtle editorial dividers derived from guaranteed-contrasting TextPrimary
    val HairlineBorder: Color
        get() = TextPrimary.copy(alpha = 0.16f)

    val DividerSubtle: Color
        get() = TextPrimary.copy(alpha = 0.10f)

    // Reactive arbitrary accent tokens with automatic contrast protection across all surfaces
    val AccentAmber: Color
        get() = ensureContrastOnSurfaces(AppAppearanceStore.effectiveAccentColor, 3.5f)

    val AccentPrimary: Color
        get() = ensureContrastOnSurfaces(
            lerp(AccentAmber, if (isLightMode) DarkInk else LightInk, 0.12f),
            3.5f
        )

    val AccentPink: Color
        get() = ensureContrastOnSurfaces(
            if (isLightMode) Color(0xFFC44955) else Color(0xFFE06C75),
            3.2f
        )

    val AccentCyan: Color
        get() = ensureContrastOnSurfaces(
            if (isLightMode) Color(0xFF3E7D77) else Color(0xFF6AA6A0),
            3.2f
        )

    fun artworkOverlayTint(): Color =
        if (contrastRatio(AccentAmber, Color(0xFF111216)) >= 3.5f) AccentAmber else Color(0xFFF3EFE6)

    val AccentMint: Color
        get() = AccentAmber

    val AccentMintGlow: Color
        get() = lerp(AccentAmber, Color.White, 0.28f)

    val PlayButtonDark: Color
        get() = if (isLightMode) Color(0xD9FAF6F0) else Color(0xCC181B22)

    // Single Primary CTA tokens (high-clarity contrast button)
    val PrimaryCtaBg: Color
        get() = TextPrimary

    val PrimaryCtaFg: Color
        get() = bestInkOn(PrimaryCtaBg)

    // Contrast-safe foreground on top of the selected accent color
    val OnAccent: Color
        get() = bestInkOn(AccentAmber)

    // Subtle ambient wash colors for radial backdrops (zero blur shader cost)
    val AmbientWarmGlow: Color
        get() = AccentAmber.copy(alpha = if (isLightMode) 0.14f else 0.16f)

    val AmbientBronzeGlow: Color
        get() = lerp(AccentAmber, Color(0xFF3B2818), 0.45f).copy(alpha = if (isLightMode) 0.08f else 0.09f)

    // Gradients for artwork cards (bottom scrim overlay — always dark enough for white artwork overlay text)
    val CardOverlayGradient: Brush
        get() {
            val scrimBase = Color(0xFF141210)
            return Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    scrimBase.copy(alpha = 0.30f),
                    scrimBase.copy(alpha = 0.72f),
                    scrimBase.copy(alpha = 0.90f)
                )
            )
        }

    val TopBarFadeGradient: Brush
        get() {
            val bg = BackgroundDark
            return Brush.verticalGradient(
                colors = listOf(
                    bg,
                    bg.copy(alpha = 0.88f),
                    Color.Transparent
                )
            )
        }

    val BottomNavGradient: Brush
        get() {
            val bg = BackgroundDark
            return Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    bg.copy(alpha = 0.94f),
                    bg
                )
            )
        }
}
