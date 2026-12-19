package com.halunhaku.tingyu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Maps Direction A tokens onto a Material3 ColorScheme so built-in controls
 * (buttons, fields, switches, ripples) follow the same palette as the
 * hand-built elements.
 */
fun tingyuColorScheme(colors: TingyuColors): ColorScheme =
    if (colors.isDark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.accent,
            inversePrimary = colors.accentPressed,
            secondary = colors.textSecondary,
            onSecondary = colors.onAccent,
            secondaryContainer = colors.surfaceRaised,
            onSecondaryContainer = colors.textPrimary,
            tertiary = colors.accentHover,
            onTertiary = colors.onAccent,
            tertiaryContainer = colors.accentSoft,
            onTertiaryContainer = colors.accent,
            background = colors.canvas,
            onBackground = colors.textPrimary,
            surface = colors.surface,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceRaised,
            onSurfaceVariant = colors.textSecondary,
            surfaceTint = colors.accent,
            inverseSurface = colors.textPrimary,
            inverseOnSurface = colors.canvas,
            error = colors.danger,
            onError = colors.onAccent,
            errorContainer = colors.accentSoft,
            onErrorContainer = colors.danger,
            outline = colors.borderStrong,
            outlineVariant = colors.border,
            scrim = colors.scrim,
            surfaceBright = colors.surfaceRaised,
            surfaceDim = colors.canvas,
            surfaceContainerLowest = colors.canvas,
            surfaceContainerLow = colors.surfaceSunken,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.surfaceRaised,
            surfaceContainerHighest = colors.overlay,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.accent,
            inversePrimary = colors.accentHover,
            secondary = colors.textSecondary,
            onSecondary = colors.onAccent,
            secondaryContainer = colors.surfaceRaised,
            onSecondaryContainer = colors.textPrimary,
            tertiary = colors.accentHover,
            onTertiary = colors.onAccent,
            tertiaryContainer = colors.accentSoft,
            onTertiaryContainer = colors.accent,
            background = colors.canvas,
            onBackground = colors.textPrimary,
            surface = colors.surface,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceRaised,
            onSurfaceVariant = colors.textSecondary,
            surfaceTint = colors.accent,
            inverseSurface = colors.textPrimary,
            inverseOnSurface = colors.canvas,
            error = colors.danger,
            onError = Color.White,
            errorContainer = colors.accentSoft,
            onErrorContainer = colors.danger,
            outline = colors.borderStrong,
            outlineVariant = colors.border,
            scrim = colors.scrim,
            surfaceBright = colors.surfaceRaised,
            surfaceDim = colors.canvas,
            surfaceContainerLowest = colors.surfaceRaised,
            surfaceContainerLow = colors.surfaceSunken,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.surfaceRaised,
            surfaceContainerHighest = colors.overlay,
        )
    }

/** Material3 Typography built from the Direction A role ladder. */
fun tingyuTypography(): Typography = Typography(
    displayLarge = TingyuType.Display,
    displayMedium = TingyuType.Display,
    displaySmall = TingyuType.H1,
    headlineLarge = TingyuType.H1,
    headlineMedium = TingyuType.H2,
    headlineSmall = TingyuType.H3,
    titleLarge = TingyuType.H2,
    titleMedium = TingyuType.H3,
    titleSmall = TingyuType.Caption,
    bodyLarge = TingyuType.Body,
    bodyMedium = TingyuType.Small,
    bodySmall = TingyuType.Label,
    labelLarge = TingyuType.Label,
    labelMedium = TingyuType.Overline,
    labelSmall = TingyuType.Overline,
)

/** Shapes ladder: XS 4 / SM 8 / MD 12 / LG 16 / XL 22. */
fun tingyuShapes(): Shapes = Shapes(
    extraSmall = RoundedCornerShape(TingyuRadii.XS),
    small = RoundedCornerShape(TingyuRadii.SM),
    medium = RoundedCornerShape(TingyuRadii.MD),
    large = RoundedCornerShape(TingyuRadii.LG),
    extraLarge = RoundedCornerShape(TingyuRadii.XL),
)

/**
 * The app theme. Provides both the Direction A palette via
 * [LocalTingyuColors] and a Material3 [ColorScheme] derived from it.
 *
 * Dark mode uses no elevation: components separate layers with surfaceRaised
 * and a 1.dp border instead of shadows (use [tingyuElevation]).
 */
@Composable
fun TingyuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = tingyuColors(darkTheme)
    val colorScheme = tingyuColorScheme(colors)
    CompositionLocalProvider(LocalTingyuColors provides colors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = tingyuTypography(),
            shapes = tingyuShapes(),
            content = content,
        )
    }
}

/** Convenience accessor: `TingyuTheme.colors.accent`. */
object TingyuTheme {
    val colors: TingyuColors
        @Composable
        @ReadOnlyComposable
        get() = LocalTingyuColors.current
}

/**
 * Shadow elevation for a surface. Dark mode keeps elevation at 0.dp and
 * relies on surfaceRaised + 1.dp border; light mode uses the given value.
 */
@Composable
fun tingyuElevation(light: Dp = 2.dp): Dp =
    if (LocalTingyuColors.current.isDark) 0.dp else light

/** Hairline border width used to separate dark surfaces. */
val TingyuHairline: Dp = 1.dp
