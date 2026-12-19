package com.halunhaku.tingyu

import androidx.compose.ui.graphics.Color
import com.halunhaku.tingyu.ui.theme.TingyuColorsDark
import com.halunhaku.tingyu.ui.theme.TingyuColorsLight
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSizes
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import com.halunhaku.tingyu.ui.theme.tingyuColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the Direction A palette and type ladder to client/internal/ui/tokens/tokens.go.
 * A drift here means the Android and desktop clients stopped sharing one design.
 */
class TingyuTokensTest {

    @Test
    fun lightPaletteMatchesDesktopTokens() {
        val c = TingyuColorsLight
        assertFalse(c.isDark)
        assertEquals(Color(0xFFF4F4F1), c.canvas)
        assertEquals(Color(0xFFFCFCFA), c.surface)
        assertEquals(Color(0xFFECECE7), c.surfaceSunken)
        assertEquals(Color(0xFFFFFFFF), c.surfaceRaised)
        assertEquals(Color(0xFFE1E1DA), c.border)
        assertEquals(Color(0xFFCFCFC6), c.borderStrong)
        assertEquals(Color(0xFF17171A), c.textPrimary)
        assertEquals(Color(0xFF5E5E63), c.textSecondary)
        assertEquals(Color(0xFF62626A), c.textTertiary)
        assertEquals(Color(0xFFA9A9AE), c.textDisabled)
        assertEquals(Color(0xFFB01B2E), c.accent)
        assertEquals(Color(0xFFC0182B), c.accentHover)
        assertEquals(Color(0xFFA81226), c.accentPressed)
        assertEquals(Color(0xFFFFFFFF), c.onAccent)
        assertEquals(Color(0xFF1F6B45), c.success)
        assertEquals(Color(0xFF8A5209), c.warning)
        assertEquals(Color(0xFFA8201A), c.danger)
        assertEquals(Color(0xFFE6E6E0), c.skeletonBase)
        assertEquals(Color(0xFFF6F6F2), c.skeletonHighlight)
        assertEquals(Color(0xFFE7E7E1), c.coverPlaceholder)
        assertEquals(0.72f, c.glassAlpha, 0.0001f)
        assertEquals(0.38f, c.scrimAlpha, 0.0001f)
        assertEquals(0.05f, c.hover.alpha, 0.002f)
        assertEquals(0.08f, c.pressed.alpha, 0.002f)
        assertEquals(0.12f, c.selected.alpha, 0.002f)
    }

    @Test
    fun darkPaletteMatchesDesktopTokens() {
        val c = TingyuColorsDark
        assertTrue(c.isDark)
        assertEquals(Color(0xFF0E0E10), c.canvas)
        assertEquals(Color(0xFF161618), c.surface)
        assertEquals(Color(0xFF101012), c.surfaceSunken)
        assertEquals(Color(0xFF1C1C20), c.surfaceRaised)
        assertEquals(Color(0xFF2B2B31), c.border)
        assertEquals(Color(0xFF3B3B43), c.borderStrong)
        assertEquals(Color(0xFFF3F3F5), c.textPrimary)
        assertEquals(Color(0xFFA0A0A8), c.textSecondary)
        assertEquals(Color(0xFF92929C), c.textTertiary)
        assertEquals(Color(0xFF5A5A62), c.textDisabled)
        assertEquals(Color(0xFFF26D7E), c.accent)
        assertEquals(Color(0xFFFF8A97), c.accentHover)
        assertEquals(Color(0xFFE8455A), c.accentPressed)
        assertEquals(Color(0xFF0E0E10), c.onAccent)
        assertEquals(Color(0xFF5BD98F), c.success)
        assertEquals(Color(0xFFE3A85B), c.warning)
        assertEquals(Color(0xFFFF7066), c.danger)
        assertEquals(0.56f, c.glassAlpha, 0.0001f)
        assertEquals(0.56f, c.scrimAlpha, 0.0001f)
        assertNotEquals(TingyuColorsLight.accent, c.accent)
        assertEquals(TingyuColorsDark, tingyuColors(true))
        assertEquals(TingyuColorsLight, tingyuColors(false))
    }

    @Test
    fun spacingRadiiAndSizesMatchLadder() {
        assertEquals(4f, TingyuSpace.Space4.value, 0.001f)
        assertEquals(8f, TingyuSpace.Space8.value, 0.001f)
        assertEquals(12f, TingyuSpace.Space12.value, 0.001f)
        assertEquals(16f, TingyuSpace.Space16.value, 0.001f)
        assertEquals(24f, TingyuSpace.Space24.value, 0.001f)
        assertEquals(32f, TingyuSpace.PagePadding.value, 0.001f)

        assertEquals(4f, TingyuRadii.XS.value, 0.001f)
        assertEquals(8f, TingyuRadii.SM.value, 0.001f)
        assertEquals(12f, TingyuRadii.MD.value, 0.001f)
        assertEquals(16f, TingyuRadii.LG.value, 0.001f)
        assertEquals(22f, TingyuRadii.XL.value, 0.001f)

        assertEquals(56f, TingyuSizes.TrackRowMinHeight.value, 0.001f)
        assertEquals(48f, TingyuSizes.TouchTargetMin.value, 0.001f)
    }

    @Test
    fun typeLadderMatchesDesktopRoles() {
        assertEquals(40f, TingyuType.Display.fontSize.value, 0.001f)
        assertEquals(28f, TingyuType.H1.fontSize.value, 0.001f)
        assertEquals(20f, TingyuType.H2.fontSize.value, 0.001f)
        assertEquals(15f, TingyuType.H3.fontSize.value, 0.001f)
        assertEquals(14f, TingyuType.Body.fontSize.value, 0.001f)
        assertEquals(13f, TingyuType.Small.fontSize.value, 0.001f)
        assertEquals(12f, TingyuType.Label.fontSize.value, 0.001f)
        assertEquals(11f, TingyuType.Overline.fontSize.value, 0.001f)
        assertEquals("tnum", TingyuType.Num.fontFeatureSettings)
        assertEquals("tnum", TingyuType.NumSm.fontFeatureSettings)
        assertEquals(15f, TingyuType.Lyric.fontSize.value, 0.001f)
        assertEquals(18f, TingyuType.LyricActive.fontSize.value, 0.001f)
    }
}
