package com.snaptask.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.snaptask.app.domain.ThemeMode
import kotlin.math.abs
import kotlin.random.Random

/**
 * Фон космических тем: «Небула» рисует пурпурную туманность, «Галактика» —
 * звёздное небо с диагональной полосой Млечного Пути. Всё рисуется процедурно
 * на Canvas, поэтому не добавляет вес APK и не зависит от разрешения экрана.
 */
@Composable
fun CosmicBackground(mode: ThemeMode, modifier: Modifier = Modifier) {
    val stars = remember(mode) { generateStars(mode) }
    Canvas(modifier = modifier.fillMaxSize()) {
        when (mode) {
            ThemeMode.NEBULA -> {
                drawNebula()
                drawStars(stars, strength = 0.75f)
            }
            ThemeMode.GALAXY -> {
                drawGalaxy()
                drawStars(stars, strength = 1f)
            }
            else -> Unit
        }
    }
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
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNebula() {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            0f to Color(0xFF070312),
            0.42f to Color(0xFF160A2E),
            1f to Color(0xFF080314),
        ),
    )
    // Основное пурпурное облако туманности.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0xD0B026D3), Color(0x887C3AED), Color(0x006D28D9)),
            center = Offset(w * 0.68f, h * 0.25f),
            radius = w * 0.88f,
        ),
    )
    // Яркое розово-сиреневое ядро.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0xA6F0ABFC), Color(0x5CE879F9), Color(0x00C026D3)),
            center = Offset(w * 0.72f, h * 0.21f),
            radius = w * 0.4f,
        ),
    )
    // Фиолетовое облако слева.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0xB05B21B6), Color(0x405B21B6), Color(0x002E1065)),
            center = Offset(w * 0.16f, h * 0.5f),
            radius = w * 0.72f,
        ),
    )
    // Синий акцент внизу слева.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x553B82F6), Color(0x002563EB)),
            center = Offset(w * 0.08f, h * 0.8f),
            radius = w * 0.62f,
        ),
    )
    // Розово-малиновое облако справа внизу.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x66DB2777), Color(0x00BE185D)),
            center = Offset(w * 0.84f, h * 0.66f),
            radius = w * 0.62f,
        ),
    )
    // Тёмная виньетка по краям, чтобы текст оставался читаемым.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color.Transparent, Color(0x26000000), Color(0xB3060210)),
            center = Offset(w * 0.5f, h * 0.42f),
            radius = h * 0.8f,
        ),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGalaxy() {
    val w = size.width
    val h = size.height
    val maxDim = maxOf(w, h)
    drawRect(
        Brush.linearGradient(
            0f to Color(0xFF05020F),
            0.5f to Color(0xFF100829),
            1f to Color(0xFF050212),
            start = Offset(0f, 0f),
            end = Offset(w, h),
        ),
    )
    // Полоса галактики по диагонали (снизу слева вверх направо).
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x994C1D95), Color(0x554C1D95), Color(0x004C1D95)),
            center = Offset(w * 0.26f, h * 0.72f),
            radius = maxDim * 0.62f,
        ),
    )
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x883B2A8C), Color(0x443B2A8C), Color(0x003B2A8C)),
            center = Offset(w * 0.5f, h * 0.46f),
            radius = maxDim * 0.52f,
        ),
    )
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x808B5CF6), Color(0x3D8B5CF6), Color(0x008B5CF6)),
            center = Offset(w * 0.78f, h * 0.2f),
            radius = maxDim * 0.46f,
        ),
    )
    // Сиренево-розовое ядро галактики.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x8CF0ABFC), Color(0x40E879F9), Color(0x00C026D3)),
            center = Offset(w * 0.58f, h * 0.38f),
            radius = maxDim * 0.26f,
        ),
    )
    // Холодный синий акцент у нижнего левого края.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color(0x552563EB), Color(0x002563EB)),
            center = Offset(w * 0.12f, h * 0.86f),
            radius = maxDim * 0.42f,
        ),
    )
    // Тёмная пылевая полоса вдоль галактики.
    drawRect(
        Brush.linearGradient(
            0f to Color(0x00060210),
            0.45f to Color(0x66060210),
            0.6f to Color(0x00060210),
            start = Offset(w * 0.1f, h * 0.2f),
            end = Offset(w * 0.9f, h * 0.85f),
        ),
    )
    // Виньетка.
    drawRect(
        Brush.radialGradient(
            colors = listOf(Color.Transparent, Color(0x33000000), Color(0xB3050210)),
            center = Offset(w * 0.5f, h * 0.45f),
            radius = maxDim * 0.8f,
        ),
    )
}

private data class Star(
    val x: Float,
    val y: Float,
    val radiusDp: Float,
    val alpha: Float,
    val sparkle: Boolean,
)

private fun generateStars(mode: ThemeMode): List<Star> {
    val random = when (mode) {
        ThemeMode.NEBULA -> Random(7331)
        ThemeMode.GALAXY -> Random(2049)
        else -> return emptyList()
    }
    val stars = ArrayList<Star>()
    if (mode == ThemeMode.NEBULA) {
        repeat(150) {
            stars += Star(
                x = random.nextFloat(),
                y = random.nextFloat(),
                radiusDp = 0.5f + random.nextFloat() * 1.1f,
                alpha = 0.25f + random.nextFloat() * 0.65f,
                sparkle = false,
            )
        }
        // Сгущение звёзд вокруг яркого ядра туманности.
        repeat(70) {
            stars += Star(
                x = (0.68f + gaussian(random) * 0.17f).coerceIn(0f, 1f),
                y = (0.24f + gaussian(random) * 0.15f).coerceIn(0f, 1f),
                radiusDp = 0.6f + random.nextFloat() * 1.3f,
                alpha = 0.35f + random.nextFloat() * 0.6f,
                sparkle = false,
            )
        }
    } else {
        repeat(170) {
            stars += Star(
                x = random.nextFloat(),
                y = random.nextFloat(),
                radiusDp = 0.45f + random.nextFloat() * 1.0f,
                alpha = 0.22f + random.nextFloat() * 0.6f,
                sparkle = false,
            )
        }
        // Звёзды вдоль диагональной полосы галактики.
        repeat(190) {
            val x = random.nextFloat()
            val lineY = 0.98f - 0.92f * x
            val y = (lineY + gaussian(random) * 0.085f).coerceIn(0f, 1f)
            stars += Star(
                x = x,
                y = y,
                radiusDp = 0.5f + random.nextFloat() * 1.15f,
                alpha = 0.35f + random.nextFloat() * 0.6f,
                sparkle = false,
            )
        }
    }
    // Несколько ярких звёзд с лучиками.
    repeat(8) {
        stars += Star(
            x = 0.08f + random.nextFloat() * 0.84f,
            y = 0.08f + random.nextFloat() * 0.84f,
            radiusDp = 1.5f + random.nextFloat() * 0.8f,
            alpha = 0.8f + random.nextFloat() * 0.2f,
            sparkle = true,
        )
    }
    return stars
}

/** Приближение нормального распределения суммой трёх равномерных величин. */
private fun gaussian(random: Random): Float =
    (random.nextFloat() + random.nextFloat() + random.nextFloat() - 1.5f) * 1.4f

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStars(
    stars: List<Star>,
    strength: Float,
) {
    val density = this.density
    for (star in stars) {
        val center = Offset(star.x * size.width, star.y * size.height)
        val radius = star.radiusDp * density
        val alpha = (star.alpha * strength).coerceIn(0f, 1f)
        if (star.sparkle) {
            drawCircle(Color(0x44E9D5FF), radius * 3.4f, center)
            drawCircle(Color.White.copy(alpha = alpha), radius, center)
            val ray = radius * 5f
            val rayColor = Color(0xFFEDE9FE).copy(alpha = alpha * 0.55f)
            drawLine(
                color = rayColor,
                start = Offset(center.x - ray, center.y),
                end = Offset(center.x + ray, center.y),
                strokeWidth = density * 0.7f,
            )
            drawLine(
                color = rayColor,
                start = Offset(center.x, center.y - ray),
                end = Offset(center.x, center.y + ray),
                strokeWidth = density * 0.7f,
            )
            // Мягкое диагональное свечение вокруг яркой звезды.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x55F5F3FF), Color.Transparent),
                    center = center,
                    radius = radius * 5.5f,
                ),
                radius = radius * 5.5f,
                center = center,
            )
        } else {
            drawCircle(Color(0xFFF1ECFF).copy(alpha = alpha), radius, center)
        }
    }
}

/** Насколько звезда далека от диагональной полосы галактики (для отладки/тестов). */
internal fun galaxyBandDistance(x: Float, y: Float): Float = abs(y - (0.98f - 0.92f * x))
