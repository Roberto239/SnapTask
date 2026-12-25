package com.snaptask.app.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.snaptask.app.ui.components.SnapOutlinedButton
import com.snaptask.app.ui.components.snapFieldColors
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
internal class AiSettingsViewModel @Inject constructor(
    private val preferences: AiPreferences,
) : ViewModel() {
    val state = MutableStateFlow<AiSettings?>(null)
    var error by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun refresh() = change { }
    fun mode(value: AiMode) = change { setMode(value) }
    fun consent(allow: Boolean, textOnly: Boolean) = change { setConsent(allow, textOnly) }
    fun key(provider: Provider, value: String?) = change { setKey(provider, value) }

    private fun change(action: AiPreferences.() -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                state.value = withContext(Dispatchers.IO) {
                    preferences.action()
                    preferences.settings()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Не удалось изменить настройки. Проверьте хранилище и Android Keystore."
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun AiSettingsCard() {
    val vm: AiSettingsViewModel = hiltViewModel()
    val settings by vm.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Provider?>(null) }
    var consentForTextOnly by remember { mutableStateOf<Boolean?>(null) }
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Анализ снимков", style = MaterialTheme.typography.titleMedium)
            vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val current = settings ?: return@Column
            val options = current.options
            AiMode.entries.forEach { mode ->
                val selected = mode == options.mode
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected, !vm.busy, Role.RadioButton) { vm.mode(mode) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected, onClick = null, enabled = !vm.busy)
                    Text(mode.label)
                }
            }
            val explanation = when (options.mode) {
                AiMode.AUTO -> "Если онлайн-анализ недоступен, задачу разберёт телефон."
                AiMode.ONLINE -> "При ошибке вы увидите причину. Для анализа нужны ключ и согласие."
                AiMode.OFFLINE -> "Текст и снимки обрабатываются на телефоне без подключения к сети."
            }
            Hint("Текст всегда распознаётся на телефоне. $explanation")
            if (options.mode != AiMode.OFFLINE) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Отправлять только текст", Modifier.weight(1f))
                    Switch(options.textOnly, enabled = !vm.busy, onCheckedChange = { textOnly ->
                        if (!textOnly && options.consent) consentForTextOnly = false
                        else vm.consent(options.consent, textOnly)
                    })
                }
                Hint("OpenRouter → Gemini API, если добавлен его ключ. Только бесплатные модели. " +
                    "Использовано запросов сегодня: ${current.used} из $DAILY_LIMIT, включая каталог моделей и повторы.")
                if (!options.consent) {
                    Hint("Отправка выключена. Бесплатные сервисы могут хранить данные и обучать на них модели.")
                    SnapOutlinedButton(
                        onClick = { consentForTextOnly = options.textOnly },
                        enabled = !vm.busy,
                    ) { Text("Настроить отправку") }
                }
            }
            if (options.consent) {
                TextButton(onClick = { vm.consent(false, options.textOnly) }, enabled = !vm.busy) {
                    Text("Отозвать согласие")
                }
            }
            Provider.entries.forEach { provider ->
                val saved = provider in options.providers
                if (options.mode != AiMode.OFFLINE || saved) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(provider.label, Modifier.weight(1f))
                        if (saved) {
                            TextButton(onClick = { vm.key(provider, null) }, enabled = !vm.busy) {
                                Text("Удалить ключ")
                            }
                        } else {
                            TextButton(onClick = { editing = provider }, enabled = !vm.busy) {
                                Text("Добавить ключ")
                            }
                        }
                    }
                }
            }
            if (options.providers.isNotEmpty()) {
                Hint("Ключи зашифрованы на телефоне. Для полного отзыва удалите ключ и в кабинете сервиса.")
            }
        }
    }
    consentForTextOnly?.let { textOnly ->
        val data = if (textOnly) "распознанный текст без снимка" else "снимок без метаданных и распознанный текст"
        AlertDialog(
            onDismissRequest = { consentForTextOnly = null },
            title = { Text("Разрешить онлайн-анализ?") },
            text = {
                Text("При анализе SnapTask будет отправлять $data и сегодняшнюю дату " +
                    "в OpenRouter и его поставщикам моделей или в Google (Gemini API), если добавлены " +
                    "их ключи. Возможна одна повторная отправка, в том числе другому сервису.\n\n" +
                    "Бесплатные сервисы могут сохранять данные, проверять их вручную и использовать " +
                    "для обучения. Не отправляйте конфиденциальные документы. " +
                    "Согласие можно отозвать для следующих запросов.")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.consent(true, textOnly)
                    consentForTextOnly = null
                }) { Text("Разрешить") }
            },
            dismissButton = { TextButton(onClick = { consentForTextOnly = null }) { Text("Отмена") } },
        )
    }
    editing?.let { provider ->
        KeyDialog(provider, dismiss = { editing = null }, save = {
            vm.key(provider, it)
            editing = null
        })
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun KeyDialog(provider: Provider, dismiss: () -> Unit, save: (String) -> Unit) {
    // Deliberately never rememberSaveable: no credential in a saved-state bundle or ViewModel state.
    var key by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    val valid = key.length in 12..512 && key.all { it.code in 33..126 }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text("Ключ ${provider.label}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint(if (provider == Provider.GEMINI)
                    "Создайте ключ в Google AI Studio для проекта без оплаты. Используется Gemma 4 через Gemini API."
                else "Создайте ключ на openrouter.ai/settings/keys. Разрешены только бесплатные модели.")
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim().take(513) },
                    label = { Text("Ключ API") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    colors = snapFieldColors(),
                )
                if (provider == Provider.GEMINI) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(confirmed, { confirmed = it })
                        Text("В проекте не подключена оплата", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && (provider != Provider.GEMINI || confirmed),
                onClick = { save(key); key = "" },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
    )
}
