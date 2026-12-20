package com.snaptask.app.ui.screens.taskeditor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.snaptask.app.ui.icons.AppIcons

/**
 * Нижний шит офлайн-диктовки: загрузка модели, запись с частичным текстом,
 * разбор сказанного и повтор при ошибке.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceInputSheet(
    phase: VoicePhase,
    target: VoiceTarget,
    text: String,
    error: String?,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Голосовой ввод",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Офлайн · GigaAM v3",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.size(4.dp))
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (phase == VoicePhase.LOADING || phase == VoicePhase.PROCESSING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        strokeWidth = 3.dp,
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.Microphone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            val status = when (phase) {
                VoicePhase.LOADING -> "Готовлю голосовую модель…"
                VoicePhase.LISTENING -> "Слушаю…"
                VoicePhase.PROCESSING -> if (text.isBlank()) "Распознаю…" else "Разбираю сказанное…"
                VoicePhase.IDLE -> if (error != null) "Не получилось" else "Готово"
            }
            Text(
                text = status,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )

            if (text.isNotBlank()) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else if (phase == VoicePhase.LISTENING) {
                Text(
                    text = if (target == VoiceTarget.DESCRIPTION) {
                        "Продиктуйте, что добавить в описание: «кабинет 12, взять полис и паспорт», " +
                            "«позвонить перед выходом». Можно сказать «очисти описание»."
                    } else {
                        "Продиктуйте задачу: «завтра в 10 позвонить маме», " +
                            "«каждый вторник в 19:00 тренировка» или " +
                            "«купить продукты: молоко, хлеб, яйца»."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            if (phase == VoicePhase.LISTENING) {
                Text(
                    text = "Запись остановится сама после паузы или через 30 секунд.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }

            when (phase) {
                VoicePhase.LISTENING -> {
                    Button(
                        onClick = onStop,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.onPrimary),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Остановить")
                    }
                    TextButton(onClick = onCancel) {
                        Text("Отмена")
                    }
                }

                VoicePhase.LOADING, VoicePhase.PROCESSING -> {
                    TextButton(onClick = onCancel) {
                        Text("Отмена")
                    }
                }

                VoicePhase.IDLE -> {
                    if (error != null) {
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Повторить")
                        }
                    }
                    TextButton(onClick = onCancel) {
                        Text("Закрыть")
                    }
                }
            }
        }
    }
}
