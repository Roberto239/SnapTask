package com.snaptask.app.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.snaptask.app.R
import com.snaptask.app.domain.ThemeMode

/** Drawable-ресурс обоев для темы или null для базовых тем без обоев. */
@DrawableRes
fun ThemeMode.wallpaperPhotoRes(): Int? = when (this) {
    ThemeMode.NEBULA -> R.drawable.wp_nebula
    ThemeMode.GALAXY -> R.drawable.wp_galaxy
    ThemeMode.SAKURA -> R.drawable.wp_sakura
    ThemeMode.LAVENDER -> R.drawable.wp_lavender
    ThemeMode.CLOUDS -> R.drawable.wp_clouds
    ThemeMode.NEON -> R.drawable.wp_neon
    ThemeMode.MOON -> R.drawable.wp_moon
    ThemeMode.BUTTERFLY -> R.drawable.wp_butterfly
    ThemeMode.AUTUMN -> R.drawable.wp_autumn
    ThemeMode.AMETHYST -> R.drawable.wp_amethyst
    ThemeMode.NIGHT_DRIVE -> R.drawable.wp_night_drive
    ThemeMode.SPRING_DRIVE -> R.drawable.wp_spring_drive
    ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK -> null
}

/** Мини-превью темы для списка в настройках. */
fun themeSwatchBrush(mode: ThemeMode): Brush = when (mode) {
    ThemeMode.NEBULA -> Brush.linearGradient(
        listOf(Color(0xFF1B0B33), Color(0xFF7E22CE), Color(0xFFF0ABFC)),
    )
    ThemeMode.GALAXY -> Brush.linearGradient(
        listOf(Color(0xFF06031A), Color(0xFF3B2A8C), Color(0xFF93C5FD)),
    )
    ThemeMode.LIGHT -> Brush.linearGradient(
        listOf(Color(0xFFFFFFFF), Color(0xFFDCE6FF), Color(0xFFEDE0FF)),
    )
    ThemeMode.DARK -> Brush.linearGradient(
        listOf(Color(0xFF11141D), Color(0xFF1B2A4A), Color(0xFF2B1C40)),
    )
    ThemeMode.SYSTEM -> Brush.linearGradient(
        listOf(Color(0xFF11141D), Color(0xFF326BE6), Color(0xFFF7F8FC)),
    )
    // Обои в списке базовых тем не используются: для них есть WallpaperPreview.
    else -> Brush.linearGradient(
        listOf(Color(0xFF1F0A12), Color(0xFFFFB7CD)),
    )
}

/**
 * Фон под контентом приложения: обои с затемняющей вуалью, чтобы заголовки,
 * подписи и промежутки между карточками оставались читаемыми на любом изображении.
 * Сами элементы управления дополнительно получают плотные заливки и контуры.
 */
@Composable
fun WallpaperBackground(mode: ThemeMode, modifier: Modifier = Modifier) {
    val res = mode.wallpaperPhotoRes() ?: return
    Box(modifier = modifier.fillMaxSize()) {
        Image(
            painter = painterResource(res),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xD9000000),
                        0.22f to Color(0x8C000000),
                        0.72f to Color(0x8C000000),
                        1f to Color(0xE0000000),
                    ),
                ),
        )
    }
}

/** Превью обоев для окна выбора и карточки в настройках. */
@Composable
fun WallpaperPreview(mode: ThemeMode, modifier: Modifier = Modifier) {
    val res = mode.wallpaperPhotoRes() ?: return
    Image(
        painter = painterResource(res),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}
