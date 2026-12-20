package com.snaptask.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.snaptask.app.domain.ThemeMode

/** Текущая космическая тема (для фона-туманности) или null для обычных тем. */
val LocalCosmicTheme = staticCompositionLocalOf<ThemeMode?> { null }

private val DarkColors = darkColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1B2A4A),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Purple,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF2B1C40),
    onSecondaryContainer = Color(0xFFEADDFF),
    tertiary = Success,
    onTertiary = Color(0xFF06251D),
    background = BackgroundDark,
    onBackground = OnDark,
    surface = SurfaceDark,
    onSurface = OnDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = MutedDark,
    outline = OutlineDark,
    error = ErrorRed,
    onError = Color.White,
)

private val LightColors = lightColorScheme(
    primary = BlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF0B1B3A),
    secondary = PurpleDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE0FF),
    onSecondaryContainer = Color(0xFF24103D),
    tertiary = SuccessDark,
    onTertiary = Color.White,
    background = BackgroundLight,
    onBackground = OnLight,
    surface = SurfaceLight,
    onSurface = OnLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = MutedLight,
    outline = OutlineLight,
    error = Color(0xFFB3261E),
)

/** «Небула»: тёмно-фиолетовая тема с пурпурной туманностью на фоне. */
private val NebulaColors = darkColorScheme(
    primary = NebulaPrimary,
    onPrimary = Color(0xFF3B0A4A),
    primaryContainer = Color(0xFF5A1E78),
    onPrimaryContainer = Color(0xFFFCE7FF),
    inversePrimary = Color(0xFFA21CAF),
    secondary = NebulaSecondary,
    onSecondary = Color(0xFF2B0B4D),
    secondaryContainer = Color(0xFF4A2380),
    onSecondaryContainer = Color(0xFFF3E8FF),
    tertiary = NebulaTertiary,
    onTertiary = Color(0xFF4A0D3A),
    tertiaryContainer = Color(0xFF5B1F4D),
    onTertiaryContainer = Color(0xFFFFD8F3),
    background = NebulaBackground,
    onBackground = Color(0xFFF5EDFF),
    surface = NebulaSurface,
    onSurface = Color(0xFFF5EDFF),
    surfaceVariant = NebulaSurfaceVariant,
    onSurfaceVariant = Color(0xFFD2C2EE),
    surfaceTint = NebulaPrimary,
    inverseSurface = Color(0xFFF5EDFF),
    inverseOnSurface = Color(0xFF231436),
    error = Color(0xFFFF6B8A),
    onError = Color(0xFF3B0710),
    errorContainer = Color(0xFF5B1430),
    onErrorContainer = Color(0xFFFFD9E2),
    outline = Color(0xFF5A4380),
    outlineVariant = Color(0xFF3A2A5C),
    scrim = Color.Black,
    surfaceBright = Color(0xFF3A2360),
    surfaceDim = Color(0xFF0B0518),
    surfaceContainerLowest = Color(0xF00D061D),
    surfaceContainerLow = Color(0xEB150B29),
    surfaceContainer = Color(0xF01B0F33),
    surfaceContainerHigh = Color(0xF5221340),
    surfaceContainerHighest = Color(0xF52A184D),
)

/** «Галактика»: тёмно-фиолетовое звёздное небо с полосой галактики на фоне. */
private val GalaxyColors = darkColorScheme(
    primary = GalaxyPrimary,
    onPrimary = Color(0xFF1B0F52),
    primaryContainer = Color(0xFF33217A),
    onPrimaryContainer = Color(0xFFEDE9FE),
    inversePrimary = Color(0xFF6D28D9),
    secondary = GalaxySecondary,
    onSecondary = Color(0xFF0B2545),
    secondaryContainer = Color(0xFF1E2C63),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = GalaxyTertiary,
    onTertiary = Color(0xFF3F0D4D),
    tertiaryContainer = Color(0xFF52206B),
    onTertiaryContainer = Color(0xFFFAE8FF),
    background = GalaxyBackground,
    onBackground = Color(0xFFF1EEFF),
    surface = GalaxySurface,
    onSurface = Color(0xFFF1EEFF),
    surfaceVariant = GalaxySurfaceVariant,
    onSurfaceVariant = Color(0xFFC3C2E8),
    surfaceTint = GalaxyPrimary,
    inverseSurface = Color(0xFFF1EEFF),
    inverseOnSurface = Color(0xFF1A1333),
    error = Color(0xFFFF6B7A),
    onError = Color(0xFF3B0710),
    errorContainer = Color(0xFF5B1430),
    onErrorContainer = Color(0xFFFFD9E2),
    outline = Color(0xFF4A417A),
    outlineVariant = Color(0xFF2E2655),
    scrim = Color.Black,
    surfaceBright = Color(0xFF352A68),
    surfaceDim = Color(0xFF06030F),
    surfaceContainerLowest = Color(0xF00A0620),
    surfaceContainerLow = Color(0xEB120B2B),
    surfaceContainer = Color(0xF0170F36),
    surfaceContainerHigh = Color(0xF51E1543),
    surfaceContainerHighest = Color(0xF5261B50),
)

@Composable
fun SnapTaskTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.NEBULA, ThemeMode.GALAXY -> true
    }
    val colors = when (themeMode) {
        ThemeMode.NEBULA -> NebulaColors
        ThemeMode.GALAXY -> GalaxyColors
        ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK ->
            if (darkTheme) DarkColors else LightColors
    }
    val cosmic = themeMode.takeIf { it == ThemeMode.NEBULA || it == ThemeMode.GALAXY }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalCosmicTheme provides cosmic) {
        MaterialTheme(
            colorScheme = colors,
            typography = SnapTaskTypography,
            content = content,
        )
    }
}
