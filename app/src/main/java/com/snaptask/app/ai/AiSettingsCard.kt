package com.snaptask.app.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.update.UpdateViewModel
import com.snaptask.app.vlm.ModelChoice

@Composable
fun AiSettingsCard() {
    val vm: UpdateViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val packInstalled = state.installed.contains(ModelChoice.PACK_17B)
    val selected = state.selectedModel
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Анализ снимков", style = MaterialTheme.typography.titleMedium)
            Text(
                "Текст, фото и голос обрабатываются на телефоне без подключения к сети " +
                    "и без отправки данных.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selected == ModelChoice.PACK_17B,
                    onClick = { if (packInstalled) vm.choosePack() },
                )
                Text("Qwen3-1.7B · основная модель", style = MaterialTheme.typography.bodyLarge)
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selected == ModelChoice.BUILTIN_06B,
                    onClick = { vm.chooseBuiltIn() },
                )
                Text("Qwen3-0.6B · встроенная", style = MaterialTheme.typography.bodyLarge)
            }
            Text(
                when {
                    !packInstalled -> "Пакет 1.7B ещё не загружен. Скачайте его в разделе «Обновления»; " +
                        "до этого используется встроенная 0.6B."
                    selected == ModelChoice.PACK_17B -> "Сейчас активна Qwen3-1.7B."
                    else -> "Сейчас активна встроенная Qwen3-0.6B."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
