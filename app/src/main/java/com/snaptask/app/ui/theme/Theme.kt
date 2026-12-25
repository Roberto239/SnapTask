package com.snaptask.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.snaptask.app.domain.ThemeMode

/** Текущие обои (космические или фото) или null для базовых тем без обоев. */
val LocalWallpaperTheme = staticCompositionLocalOf<ThemeMode?> { null }

private val DarkColors = darkColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    inversePrimary = BlueDark,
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
    outlineVariant = Color(0xFF40485D),
    error = ErrorRed,
    onError = Color.White,
    surfaceTint = Blue,
    surfaceContainerLowest = Color(0xFF0C0F16),
    surfaceContainerLow = Color(0xFF171B26),
    surfaceContainer = Color(0xFF1D2230),
    surfaceContainerHigh = Color(0xFF262C3C),
    surfaceContainerHighest = Color(0xFF30374A),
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
    outlineVariant = Color(0xFFD5DBE8),
    error = Color(0xFFB3261E),
    onError = Color.White,
    surfaceTint = BlueDark,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F7FC),
    surfaceContainer = Color(0xFFEEF1F8),
    surfaceContainerHigh = Color(0xFFE8ECF5),
    surfaceContainerHighest = Color(0xFFE2E7F2),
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
    outline = Color(0xFFA98AD6),
    outlineVariant = Color(0xFF876BB8),
    scrim = Color.Black,
    surfaceBright = Color(0xFF3A2360),
    surfaceDim = Color(0xFF0B0518),
    surfaceContainerLowest = Color(0xFA0D061D),
    surfaceContainerLow = Color(0xF7150B29),
    surfaceContainer = Color(0xF91B0F33),
    surfaceContainerHigh = Color(0xFA221340),
    surfaceContainerHighest = Color(0xFB2A184D),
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
    outline = Color(0xFF9A93D4),
    outlineVariant = Color(0xFF746DB0),
    scrim = Color.Black,
    surfaceBright = Color(0xFF352A68),
    surfaceDim = Color(0xFF06030F),
    surfaceContainerLowest = Color(0xFA0A0620),
    surfaceContainerLow = Color(0xF7120B2B),
    surfaceContainer = Color(0xF9170F36),
    surfaceContainerHigh = Color(0xFA1E1543),
    surfaceContainerHighest = Color(0xFB261B50),
)

/**
 * Тёмная схема для фотообоев: поверхности почти непрозрачные, с оттенком обоев,
 * а контуры и заливки элементов управления достаточно контрастные, чтобы
 * кнопки, поля и чипы не сливались с пёстрым фоном.
 */
private fun photoWallpaperColors(
    base: Long,
    accent: Long,
    accentSecondary: Long,
    accentTertiary: Long,
    onAccent: Long,
): ColorScheme {
    val baseColor = Color(base)
    val accentColor = Color(accent)
    val secondaryColor = Color(accentSecondary)
    val tertiaryColor = Color(accentTertiary)
    val container = lerp(baseColor, accentColor, 0.10f)
    val onBackground = Color(0xFFF7F2FB)
    return darkColorScheme(
        primary = accentColor,
        onPrimary = Color(onAccent),
        primaryContainer = lerp(baseColor, accentColor, 0.34f),
        onPrimaryContainer = Color(0xFFFCEBFF),
        inversePrimary = lerp(baseColor, accentColor, 0.25f),
        secondary = secondaryColor,
        onSecondary = Color(onAccent),
        secondaryContainer = lerp(baseColor, secondaryColor, 0.30f),
        onSecondaryContainer = Color(0xFFF3E8FF),
        tertiary = tertiaryColor,
        onTertiary = Color(onAccent),
        tertiaryContainer = lerp(baseColor, tertiaryColor, 0.28f),
        onTertiaryContainer = Color(0xFFFFE8F4),
        background = baseColor,
        onBackground = onBackground,
        surface = container.copy(alpha = 0.97f),
        onSurface = onBackground,
        surfaceVariant = lerp(container, accentColor, 0.16f).copy(alpha = 0.97f),
        onSurfaceVariant = lerp(Color(0xFFE8DEF5), accentColor, 0.12f),
        surfaceTint = accentColor,
        inverseSurface = onBackground,
        inverseOnSurface = baseColor,
        error = Color(0xFFFF6B8A),
        onError = Color(0xFF3B0710),
        errorContainer = Color(0xFF5B1430),
        onErrorContainer = Color(0xFFFFD9E2),
        outline = lerp(container, accentColor, 0.85f),
        outlineVariant = lerp(container, accentColor, 0.70f),
        scrim = Color.Black,
        surfaceBright = lerp(container, accentColor, 0.24f),
        surfaceDim = baseColor,
        surfaceContainerLowest = baseColor.copy(alpha = 0.98f),
        surfaceContainerLow = container.copy(alpha = 0.96f),
        surfaceContainer = container.copy(alpha = 0.97f),
        surfaceContainerHigh = lerp(container, accentColor, 0.08f).copy(alpha = 0.975f),
        surfaceContainerHighest = lerp(container, accentColor, 0.14f).copy(alpha = 0.98f),
    )
}

private val SakuraColors = photoWallpaperColors(
    base = 0xFF1F0A12,
    accent = 0xFFFFB7CD,
    accentSecondary = 0xFFFF8FAE,
    accentTertiary = 0xFFFFD9A8,
    onAccent = 0xFF3D0A1C,
)

private val LavenderColors = photoWallpaperColors(
    base = 0xFF130A26,
    accent = 0xFFD8B4FE,
    accentSecondary = 0xFFE879F9,
    accentTertiary = 0xFF93C5FD,
    onAccent = 0xFF2A0B45,
)

private val CloudsColors = photoWallpaperColors(
    base = 0xFF11113F,
    accent = 0xFFC4B5FD,
    accentSecondary = 0xFF7DD3FC,
    accentTertiary = 0xFFF0ABFC,
    onAccent = 0xFF1B1050,
)

private val NeonColors = photoWallpaperColors(
    base = 0xFF070B1D,
    accent = 0xFFF0ABFC,
    accentSecondary = 0xFFE879F9,
    accentTertiary = 0xFF60A5FA,
    onAccent = 0xFF330B42,
)

private val MoonColors = photoWallpaperColors(
    base = 0xFF04101F,
    accent = 0xFF93C5FD,
    accentSecondary = 0xFF60A5FA,
    accentTertiary = 0xFFE0F2FE,
    onAccent = 0xFF08213F,
)

private val ButterflyColors = photoWallpaperColors(
    base = 0xFF140821,
    accent = 0xFFE9D5FF,
    accentSecondary = 0xFFC084FC,
    accentTertiary = 0xFF93C5FD,
    onAccent = 0xFF2B0B45,
)

private val AutumnColors = photoWallpaperColors(
    base = 0xFF1B0D08,
    accent = 0xFFFDBA74,
    accentSecondary = 0xFFF87171,
    accentTertiary = 0xFFFDE68A,
    onAccent = 0xFF3B1508,
)

private val AmethystColors = photoWallpaperColors(
    base = 0xFF130A2D,
    accent = 0xFFC4B5FD,
    accentSecondary = 0xFFA78BFA,
    accentTertiary = 0xFFF0ABFC,
    onAccent = 0xFF22104D,
)

private val NightDriveColors = photoWallpaperColors(
    base = 0xFF0C0722,
    accent = 0xFFC084FC,
    accentSecondary = 0xFFA855F7,
    accentTertiary = 0xFF60A5FA,
    onAccent = 0xFF240E4D,
)

private val SpringDriveColors = photoWallpaperColors(
    base = 0xFF1F0B16,
    accent = 0xFFF9A8D4,
    accentSecondary = 0xFFFDBA74,
    accentTertiary = 0xFFFDE68A,
    onAccent = 0xFF3F0C24,
)

@Composable
fun SnapTaskTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        else -> true
    }
    val colors = when (themeMode) {
        ThemeMode.NEBULA -> NebulaColors
        ThemeMode.GALAXY -> GalaxyColors
        ThemeMode.SAKURA -> SakuraColors
        ThemeMode.LAVENDER -> LavenderColors
        ThemeMode.CLOUDS -> CloudsColors
        ThemeMode.NEON -> NeonColors
        ThemeMode.MOON -> MoonColors
        ThemeMode.BUTTERFLY -> ButterflyColors
        ThemeMode.AUTUMN -> AutumnColors
        ThemeMode.AMETHYST -> AmethystColors
        ThemeMode.NIGHT_DRIVE -> NightDriveColors
        ThemeMode.SPRING_DRIVE -> SpringDriveColors
        ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK ->
            if (darkTheme) DarkColors else LightColors
    }
    val wallpaper = themeMode.takeIf { it.isWallpaper }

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

    CompositionLocalProvider(LocalWallpaperTheme provides wallpaper) {
        MaterialTheme(
            colorScheme = colors,
            typography = SnapTaskTypography,
            content = content,
        )
    }
}
