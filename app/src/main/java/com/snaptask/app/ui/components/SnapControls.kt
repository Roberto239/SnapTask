package com.snaptask.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.snaptask.app.ui.theme.LocalWallpaperTheme

/**
 * Плотная подложка экрана поверх обоев. Базовые темы её не получают, поэтому
 * их фон остаётся прежним, а на обоях текст и элементы управления не смешиваются
 * с пёстрым изображением.
 */
@Composable
fun Modifier.snapScreenBackground(): Modifier =
    if (LocalWallpaperTheme.current != null) {
        background(MaterialTheme.colorScheme.surfaceContainerLow)
    } else {
        this
    }

/**
 * Плотная подложка для заголовков, которые лежат прямо на фоне экрана.
 * В базовых темах не добавляет ни фона, ни отступов, поэтому их вид не меняется.
 */
@Composable
fun Modifier.snapHeaderSurface(shape: Shape = RoundedCornerShape(12.dp)): Modifier {
    if (LocalWallpaperTheme.current == null) return this
    val colors = MaterialTheme.colorScheme
    return this
        .background(colors.surfaceContainerHigh, shape)
        .border(1.dp, colors.outlineVariant, shape)
        .padding(horizontal = 12.dp, vertical = 6.dp)
}

/** Залитые поля с отчётливой рамкой — одинаково читаются на карточках и обоях. */
@Composable
fun snapFieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.onSurface,
        unfocusedTextColor = colors.onSurface,
        disabledTextColor = colors.onSurfaceVariant,
        errorTextColor = colors.onSurface,
        focusedContainerColor = colors.surfaceContainerHighest,
        unfocusedContainerColor = colors.surfaceContainerHighest,
        disabledContainerColor = colors.surfaceContainerLow,
        errorContainerColor = colors.surfaceContainerHighest,
        cursorColor = colors.primary,
        errorCursorColor = colors.error,
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.outline,
        disabledBorderColor = colors.outlineVariant,
        errorBorderColor = colors.error,
        focusedLabelColor = colors.primary,
        unfocusedLabelColor = colors.onSurfaceVariant,
        disabledLabelColor = colors.onSurfaceVariant,
        errorLabelColor = colors.error,
        focusedPlaceholderColor = colors.onSurfaceVariant,
        unfocusedPlaceholderColor = colors.onSurfaceVariant,
        focusedLeadingIconColor = colors.onSurfaceVariant,
        unfocusedLeadingIconColor = colors.onSurfaceVariant,
        focusedTrailingIconColor = colors.onSurfaceVariant,
        unfocusedTrailingIconColor = colors.onSurfaceVariant,
        focusedSupportingTextColor = colors.onSurfaceVariant,
        unfocusedSupportingTextColor = colors.onSurfaceVariant,
        errorSupportingTextColor = colors.error,
    )
}

/** Чип-выбор с плотной заливкой: выбранный залит акцентом, остальные имеют явную рамку. */
@Composable
fun SnapChoiceChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        label = { Text(label) },
        leadingIcon = leadingIcon,
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainerHighest,
            labelColor = colors.onSurface,
            iconColor = colors.primary,
            disabledContainerColor = colors.surfaceContainerLow,
            disabledLabelColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary,
            disabledSelectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.onPrimary,
            selectedLeadingIconColor = colors.onPrimary,
        ),
        border = when {
            !enabled -> BorderStroke(1.dp, colors.outlineVariant)
            selected -> BorderStroke(1.dp, colors.primary)
            else -> BorderStroke(1.dp, colors.outline)
        },
    )
}

/** Второстепенная кнопка с видимой заливкой и акцентной рамкой. */
@Composable
fun SnapOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = contentPadding,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.surfaceContainerHighest,
            contentColor = colors.onSurface,
            disabledContainerColor = colors.surfaceContainerLow,
            disabledContentColor = colors.onSurfaceVariant,
        ),
        border = BorderStroke(
            1.dp,
            if (enabled) colors.primary else colors.outlineVariant,
        ),
        content = content,
    )
}
