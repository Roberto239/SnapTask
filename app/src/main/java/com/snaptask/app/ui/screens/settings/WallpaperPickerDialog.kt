package com.snaptask.app.ui.screens.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.util.lerp
import com.snaptask.app.domain.ThemeMode
import com.snaptask.app.ui.theme.WallpaperPreview
import kotlin.math.absoluteValue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/** Доля высоты экрана, которую занимает нижнее окно обоев; остаток сверху — зона закрытия. */
private const val SHEET_HEIGHT_FRACTION = 0.88f

/**
 * Окно выбора обоев: крупное превью, которое перелистывается свайпами
 * влево и вправо по всем 12 обоям. Страница, на которой остановился
 * пользователь, сразу применяется, поэтому кнопок «Готово» и «Закрыть» нет:
 * окно закрывается нажатием на пустое место сверху над обоями (или «Назад»).
 */
@Composable
fun WallpaperPickerDialog(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val wallpapers = ThemeMode.wallpapers
    val initialPage = wallpapers.indexOf(selected).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = initialPage) { wallpapers.size }
    val currentMode = wallpapers[pagerState.currentPage]
    val noRipple = remember { MutableInteractionSource() }

    // У базовых тем первая страница — «Небула». Открытие окна само по себе её не выбирает.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { page -> onSelect(wallpapers[page]) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Пустое место над окном обоев: нажатие закрывает выбор.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(1f - SHEET_HEIGHT_FRACTION)
                    .clickable(
                        interactionSource = noRipple,
                        indication = null,
                        onClick = onDismiss,
                    )
                    .semantics { contentDescription = "Закрыть выбор обоев" },
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(SHEET_HEIGHT_FRACTION),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 3.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                ) {
                    // Верхняя полоса окна с «ручкой»: нажатие на пустое место над обоями закрывает окно.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clickable(
                                interactionSource = noRipple,
                                indication = null,
                                onClick = onDismiss,
                            )
                            .semantics { contentDescription = "Закрыть выбор обоев" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                ),
                        )
                    }
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 56.dp),
                        pageSpacing = 12.dp,
                    ) { page ->
                        val pageMode = wallpapers[page]
                        val pageOffset =
                            ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                .absoluteValue
                                .coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val scale = lerp(0.9f, 1f, 1f - pageOffset)
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = lerp(0.45f, 1f, 1f - pageOffset)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            WallpaperSlide(
                                mode = pageMode,
                                selected = pageMode == selected,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .aspectRatio(9f / 20f)
                                    .padding(vertical = 12.dp)
                                    .then(
                                        if (page == pagerState.settledPage && pageMode != selected) {
                                            Modifier
                                                .semantics { contentDescription = "Выбрать обои «${pageMode.label}»" }
                                                .clickable { onSelect(pageMode) }
                                        } else Modifier,
                                    ),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, bottom = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PagerDots(
                            count = wallpapers.size,
                            current = pagerState.currentPage,
                        )
                        Text(
                            text = currentMode.label,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(
                            text = "${pagerState.currentPage + 1} из ${wallpapers.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Крупное превью одних обоев с рамкой и галочкой у выбранных. */
@Composable
private fun WallpaperSlide(
    mode: ThemeMode,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(26.dp)
    val borderColor = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .shadow(16.dp, shape)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.border(2.5.dp, borderColor, shape)
                } else {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                },
            ),
    ) {
        WallpaperPreview(mode = mode, modifier = Modifier.fillMaxSize())
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(28.dp)
                    .background(borderColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Выбрано",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** Точки-индикаторы страниц: активная вытянута в «пилюлю». */
@Composable
private fun PagerDots(count: Int, current: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { index ->
            val isCurrent = index == current
            val width by animateDpAsState(
                targetValue = if (isCurrent) 22.dp else 8.dp,
                label = "dotWidth",
            )
            Box(
                modifier = Modifier
                    .size(width = width, height = 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (isCurrent) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        },
                    ),
            )
        }
    }
}
