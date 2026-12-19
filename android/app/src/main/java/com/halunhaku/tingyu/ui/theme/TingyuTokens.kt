package com.halunhaku.tingyu.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Direction A (声屿 1.5「静室」) design tokens.
 *
 * The values are copied verbatim from the desktop client's token layer
 * (client/internal/ui/tokens/tokens.go: Palette Light/Dark, Space, Radii,
 * Sizes, Motion durations and the 13-role type ladder) so the Android client
 * and the desktop client stay one design.
 */

/** 4pt spacing ladder plus the half steps the design keeps for details. */
object TingyuSpace {
    val Space2: Dp = 2.dp
    val Space4: Dp = 4.dp
    val Space6: Dp = 6.dp
    val Space8: Dp = 8.dp
    val Space10: Dp = 10.dp
    val Space12: Dp = 12.dp
    val Space16: Dp = 16.dp
    val Space20: Dp = 20.dp
    val Space24: Dp = 24.dp
    val Space32: Dp = 32.dp
    val Space40: Dp = 40.dp
    val Space48: Dp = 48.dp
    val Space56: Dp = 56.dp
    val Space72: Dp = 72.dp

    /** Page inset (§4.2: 32). */
    val PagePadding: Dp = 32.dp
}

/** Corner radii: XS 4 / SM 8 / MD 12 / LG 16 / XL 22 / Pill 999. */
object TingyuRadii {
    val XS: Dp = 4.dp
    val SM: Dp = 8.dp
    val MD: Dp = 12.dp
    val LG: Dp = 16.dp
    val XL: Dp = 22.dp
    val Full: Dp = 999.dp
}

/** Fixed geometry that does not follow density (§4.2 / §4.3). */
object TingyuSizes {
    val SidebarWidth: Dp = 236.dp
    val TransportHeight: Dp = 88.dp
    val PageHeaderHeight: Dp = 64.dp
    val TableRowHeight: Dp = 44.dp
    val TableHeaderHeight: Dp = 26.dp
    val TableIndex: Dp = 22.dp
    val TableCoverCol: Dp = 44.dp
    val TableCover: Dp = 30.dp
    val TableTitle: Dp = 330.dp
    val TableArtist: Dp = 170.dp
    val TableAlbum: Dp = 210.dp
    val TableDuration: Dp = 56.dp
    val TableFavorite: Dp = 30.dp
    val TableSource: Dp = 130.dp
    val StageCoverMax: Dp = 392.dp
    val StageTopBar: Dp = 60.dp
    val StagePadding: Dp = 76.dp
    val StageContentGap: Dp = 72.dp
    val CoverShelf: Dp = 126.dp
    val ToolbarControl: Dp = 32.dp
    val SidebarItem: Dp = 34.dp
    val EmptyIcon: Dp = 56.dp
    val ErrorCard: Dp = 440.dp

    val IconInline: Dp = 14.dp
    val IconCompact: Dp = 16.dp
    val IconNormal: Dp = 20.dp

    val SearchPaletteWide: Dp = 560.dp
    val SourcePanelWidth: Dp = 360.dp
    val SourcePanelHeight: Dp = 420.dp
    val SourceQR: Dp = 168.dp

    val SettingsContent: Dp = 620.dp
    val SourceCardMax: Dp = 620.dp
    val SourceInfoWidth: Dp = 288.dp

    val CompactPagePad: Dp = 24.dp
    val CompactSidebar: Dp = 208.dp
    val CompactRowHeight: Dp = 40.dp

    /** Sizes the Android touch shell adds on top of the desktop ladder. */
    val TrackRowMinHeight: Dp = 56.dp
    val TouchTargetMin: Dp = 48.dp
    val TrackRowCover: Dp = 44.dp
}

/** Motion durations (DESIGN.md §7.1 / §4.5), in milliseconds. */
object TingyuMotion {
    const val MicroMs = 90L
    const val FastMs = 120L
    const val BaseMs = 200L
    const val SheetMs = 240L
    const val StageMs = 320L
    const val CoverMs = 180L
    const val ShimmerMs = 1400L
    const val AmbientMs = 24_000L

    const val LyricsManualPauseMs = 3_000L
    const val SearchDebounceMs = 250L
}

/** Glass tint alphas (§4.2 / §10-14). */
object TingyuGlass {
    const val SidebarAlpha = 0.72f
    const val TransportAlpha = 0.56f
    const val PopoverAlpha = 0.6f
    const val SidebarAmbientWash = 0.7f
    const val StageAmbientWash = 0.86f
    const val StageAtmosphereMix = 0.5f
    const val BlurRadiusDp = 24f
}

/**
 * Complete Direction A palette for one brightness. Field names match the
 * desktop tokens.Palette, except Android naming (no `style.Color`).
 */
@Immutable
data class TingyuColors(
    val isDark: Boolean,

    val canvas: Color,
    val surface: Color,
    val surfaceSunken: Color,
    val surfaceRaised: Color,
    val overlay: Color,
    val hover: Color,
    val pressed: Color,
    val selected: Color,
    val border: Color,
    val borderStrong: Color,

    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textDisabled: Color,

    val accent: Color,
    val accentHover: Color,
    val accentPressed: Color,
    val accentSoft: Color,
    val onAccent: Color,

    val success: Color,
    val warning: Color,
    val danger: Color,
    val focus: Color,
    val scrim: Color,

    val glassTint: Color,
    val glassAlpha: Float,
    val scrimAlpha: Float,

    val skeletonBase: Color,
    val skeletonHighlight: Color,
    val coverPlaceholder: Color,

    val surfaceHoverSolid: Color,
    val surfacePressedSolid: Color,
    val scrollbar: Color,
)

/** Light palette — tokens.go Palette Light, value for value. */
val TingyuColorsLight = TingyuColors(
    isDark = false,
    canvas = Color(0xFFF4F4F1),
    surface = Color(0xFFFCFCFA),
    surfaceSunken = Color(0xFFECECE7),
    surfaceRaised = Color(0xFFFFFFFF),
    overlay = Color(0xFFFFFFFF),
    hover = Color(20 / 255f, 20 / 255f, 22 / 255f, 0.05f),
    pressed = Color(20 / 255f, 20 / 255f, 22 / 255f, 0.08f),
    selected = Color(176 / 255f, 27 / 255f, 46 / 255f, 0.12f),
    border = Color(0xFFE1E1DA),
    borderStrong = Color(0xFFCFCFC6),
    textPrimary = Color(0xFF17171A),
    textSecondary = Color(0xFF5E5E63),
    textTertiary = Color(0xFF62626A),
    textDisabled = Color(0xFFA9A9AE),
    accent = Color(0xFFB01B2E),
    accentHover = Color(0xFFC0182B),
    accentPressed = Color(0xFFA81226),
    accentSoft = Color(176 / 255f, 27 / 255f, 46 / 255f, 0.12f),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF1F6B45),
    warning = Color(0xFF8A5209),
    danger = Color(0xFFA8201A),
    focus = Color(0xFFB01B2E),
    scrim = Color(0f, 0f, 0f, 0.38f),
    glassTint = Color(0xFFFCFCFA),
    glassAlpha = 0.72f,
    scrimAlpha = 0.38f,
    skeletonBase = Color(0xFFE6E6E0),
    skeletonHighlight = Color(0xFFF6F6F2),
    coverPlaceholder = Color(0xFFE7E7E1),
    surfaceHoverSolid = Color(0xFFE9E9E4),
    surfacePressedSolid = Color(0xFFE1E1DA),
    scrollbar = Color(0f, 0f, 0f, 0.32f),
)

/** Dark palette — tokens.go Palette Dark, value for value. */
val TingyuColorsDark = TingyuColors(
    isDark = true,
    canvas = Color(0xFF0E0E10),
    surface = Color(0xFF161618),
    surfaceSunken = Color(0xFF101012),
    surfaceRaised = Color(0xFF1C1C20),
    overlay = Color(0xFF1C1C20),
    hover = Color(1f, 1f, 1f, 0.07f),
    pressed = Color(1f, 1f, 1f, 0.10f),
    selected = Color(242 / 255f, 109 / 255f, 126 / 255f, 0.15f),
    border = Color(0xFF2B2B31),
    borderStrong = Color(0xFF3B3B43),
    textPrimary = Color(0xFFF3F3F5),
    textSecondary = Color(0xFFA0A0A8),
    textTertiary = Color(0xFF92929C),
    textDisabled = Color(0xFF5A5A62),
    accent = Color(0xFFF26D7E),
    accentHover = Color(0xFFFF8A97),
    accentPressed = Color(0xFFE8455A),
    accentSoft = Color(242 / 255f, 109 / 255f, 126 / 255f, 0.15f),
    onAccent = Color(0xFF0E0E10),
    success = Color(0xFF5BD98F),
    warning = Color(0xFFE3A85B),
    danger = Color(0xFFFF7066),
    focus = Color(0xFFF26D7E),
    scrim = Color(0f, 0f, 0f, 0.56f),
    glassTint = Color(0xFF161618),
    glassAlpha = 0.56f,
    scrimAlpha = 0.56f,
    skeletonBase = Color(0xFF1E1E22),
    skeletonHighlight = Color(0xFF2A2A30),
    coverPlaceholder = Color(0xFF22222A),
    surfaceHoverSolid = Color(0xFF232326),
    surfacePressedSolid = Color(0xFF2C2C30),
    scrollbar = Color(1f, 1f, 1f, 0.35f),
)

fun tingyuColors(dark: Boolean): TingyuColors = if (dark) TingyuColorsDark else TingyuColorsLight

/** Current palette, provided by TingyuTheme. */
val LocalTingyuColors = staticCompositionLocalOf { TingyuColorsLight }

/**
 * The 13-role type ladder of tokens.go, as Compose TextStyles.
 * Sizes are sp (Flutter DIPs in the desktop token file), line heights are
 * the role's height multiple, tracking is the role's DIP tracking.
 * Numeric roles carry tabular figures ("tnum").
 */
object TingyuType {

    private fun style(
        size: Float,
        weight: Int,
        height: Float,
        track: Float = 0f,
        numeric: Boolean = false,
    ): TextStyle = TextStyle(
        fontSize = size.sp,
        fontWeight = FontWeight(weight),
        lineHeight = (size * height).sp,
        letterSpacing = track.sp,
        fontFeatureSettings = if (numeric) "tnum" else null,
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    )

    /** 40 / 700 / 1.08 / -0.8 — stage title. */
    val Display: TextStyle = style(40f, 700, 1.08f, -0.8f)
    /** 28 / 700 / 1.18 / -0.4 — page title. */
    val H1: TextStyle = style(28f, 700, 1.18f, -0.4f)
    /** 20 / 600 / 1.28 / -0.2 — group title. */
    val H2: TextStyle = style(20f, 600, 1.28f, -0.2f)
    /** 15 / 600 / 1.40 / 0 — card title. */
    val H3: TextStyle = style(15f, 600, 1.40f)
    /** 14 / 400 / 1.60 / 0 — body, row titles. */
    val Body: TextStyle = style(14f, 400, 1.60f)
    /** 13 / 400 / 1.55 / 0 — row artist/album. */
    val Small: TextStyle = style(13f, 400, 1.55f)
    /** 13 / 500 / 1.40 / +0.05 — cover card title. */
    val Caption: TextStyle = style(13f, 500, 1.40f, 0.05f)
    /** 12 / 500 / 1.35 / +0.2 — buttons, tags, nav. */
    val Label: TextStyle = style(12f, 500, 1.35f, 0.2f)
    /** 11 / 600 / 1.25 / +0.8 — table header, group label. */
    val Overline: TextStyle = style(11f, 600, 1.25f, 0.8f)
    /** 12 / 500 / 1.35 / 0 tnum — durations. */
    val Num: TextStyle = style(12f, 500, 1.35f, numeric = true)
    /** 11 / 500 / 1.30 / +0.2 tnum — counts. */
    val NumSm: TextStyle = style(11f, 500, 1.30f, 0.2f, numeric = true)
    /** 15 / 400 / 1.90 / 0 — inactive lyric line. */
    val Lyric: TextStyle = style(15f, 400, 1.90f)
    /** 18 / 600 / 1.55 / -0.1 — current lyric line. */
    val LyricActive: TextStyle = style(18f, 600, 1.55f, -0.1f)
}
