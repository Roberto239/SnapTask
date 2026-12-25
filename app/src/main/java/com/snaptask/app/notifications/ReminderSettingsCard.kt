package com.snaptask.app.notifications

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.snaptask.app.ui.components.SnapOutlinedButton
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class ReminderSettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val coordinator: ReminderCoordinator,
    private val store: ReminderStore,
) : ViewModel() {
    internal val options = store.options
    internal val test = store.test
    internal val events = store.events
    private val mutableStatus = MutableStateFlow(coordinator.status())
    internal val status = mutableStatus.asStateFlow()

    fun refresh() {
        val before = status.value
        val after = coordinator.status()
        mutableStatus.value = after
        if (after.canPost && !before.canPost || before.exact != after.exact) {
            viewModelScope.launch { coordinator.restore() }
        }
    }

    internal fun change(transform: (ReminderOptions) -> ReminderOptions) {
        viewModelScope.launch { coordinator.updateOptions(transform) }
    }

    fun runTest(count: Int) {
        refresh()
        viewModelScope.launch { coordinator.test(count) }
    }

    fun export(uri: Uri) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val report = coordinator.status().report(Build.VERSION.SDK_INT, events.value)
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                        .bufferedWriter(Charsets.UTF_8).use { it.write(report) }
                }.isSuccess
            }
            context.message(if (saved) "Журнал сохранён" else "Не удалось записать журнал")
        }
    }
}

@Composable
fun ReminderSettingsCard() {
    val model: ReminderSettingsViewModel = hiltViewModel()
    val options by model.options.collectAsStateWithLifecycle()
    val status by model.status.collectAsStateWithLifecycle()
    val test by model.test.collectAsStateWithLifecycle()
    val events by model.events.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var hints by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        if (it != null) model.export(it)
    }
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) model.refresh()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Напоминания", style = MaterialTheme.typography.titleMedium)
            ToggleRow("Закрепить ближайшую задачу", options.pinned) { selected ->
                model.change { it.copy(pinned = selected) }
            }
            Hint("Тихое уведомление обновляется при изменении задач.")
            ToggleRow("Утренний план", options.morning) { selected ->
                model.change { it.copy(morning = selected) }
            }
            if (options.morning) {
                SnapOutlinedButton(
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, hour, minute ->
                                if (hour < 12) model.change { it.copy(minute = hour * 60 + minute) }
                                else context.message("Выберите утреннее время до 12:00")
                            },
                            options.time.hour, options.time.minute, true,
                        ).show()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("Время: ${options.time.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))}")
                }
                Hint("Один раз до полудня, только если на сегодня есть незавершённые задачи.")
            }
            HorizontalDivider()
            Text("Диагностика", style = MaterialTheme.typography.titleMedium)
            SettingsRow(
                title = "Уведомления",
                detail = when {
                    !status.notifications -> "Выключены для приложения"
                    !status.channel -> "Канал напоминаний выключен"
                    else -> "Разрешены"
                },
                good = status.canPost,
            ) {
                val intent = if (status.notifications && !status.channel) {
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, ReminderContract.CHANNEL_ID)
                } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                context.openSettings(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SettingsRow(
                    "Точные будильники",
                    if (status.exact) "Разрешены" else "Приблизительно, возможна задержка",
                    status.exact,
                ) {
                    context.openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.appUri()))
                }
            }
            Hint(
                when {
                    status.backgroundRestricted -> "Android ограничивает работу в фоне."
                    status.unrestricted -> "Ограничения экономии заряда сняты."
                    else -> "Для приложения действует оптимизация батареи."
                },
            )
            TextButton(onClick = { hints = !hints }) {
                Text(if (hints) "Скрыть советы" else "Если уведомления опаздывают · XOS")
            }
            if (hints) {
                Hint(
                    "Проверьте режим «Не беспокоить» и разрешения канала. На Infinix с XOS " +
                        "включите автозапуск SnapTask в Phone Master и разрешите работу в фоне. " +
                        "При задержках можно отключить оптимизацию для SnapTask. Это увеличит расход заряда.",
                )
                TextButton(onClick = {
                    context.openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }) { Text("Настройки батареи") }
                TextButton(onClick = {
                    context.openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, context.appUri()))
                }) { Text("Настройки приложения") }
            }
            if (test == null) {
                SnapOutlinedButton(onClick = { model.runTest(1) }, enabled = status.canPost) {
                    Text("Тест через 10 секунд")
                }
                TextButton(onClick = { model.runTest(ReminderTestRun.SERIES_SIZE) }, enabled = status.canPost) {
                    Text("Проверить 10 напоминаний подряд")
                }
                Hint("В серии первое уведомление придёт через 10 секунд, следующие — раз в минуту. Android может задержать сигнал в режиме сна.")
            } else {
                val run = test!!
                Text("Ожидается тест ${run.index} из ${run.count}")
                SnapOutlinedButton(onClick = { model.runTest(0) }) { Text("Остановить проверку") }
            }
            val latest = events.lastOrNull { it in diagnosticResults }
            if (latest != null) Hint(diagnosticResults.getValue(latest))
            TextButton(onClick = { export.launch("SnapTask-reminders.txt") }) {
                Text("Сохранить обезличенный журнал")
            }
            Hint("Только версия Android, состояние разрешений и коды событий. Без текста, дат, файлов и идентификаторов задач.")
        }
    }
}

private val diagnosticResults = mapOf(
    ReminderEvent.POSTED to "Последнее уведомление передано Android.",
    ReminderEvent.BLOCKED to "Android блокирует уведомления. Проверьте разрешения.",
    ReminderEvent.SCHEDULE_FAILED to "Не удалось установить будильник.",
    ReminderEvent.BACKUP_FAILED to "Точный будильник установлен без резервного сигнала.",
    ReminderEvent.FAILED to "Возникла ошибка. Проверьте настройки и повторите тест.",
)

@Composable
private fun Hint(value: String) {
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ToggleRow(title: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = enabled, onCheckedChange = change)
    }
}

@Composable
private fun SettingsRow(title: String, detail: String, good: Boolean, open: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                detail, style = MaterialTheme.typography.bodyMedium,
                color = if (good) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            )
        }
        SnapOutlinedButton(
            onClick = open,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) { Text(if (good) "Настроить" else "Разрешить") }
    }
}

private fun Context.appUri(): Uri = Uri.fromParts("package", packageName, null)

private fun Context.openSettings(intent: Intent) {
    if (runCatching { startActivity(intent) }.isFailure &&
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri())) }.isFailure
    ) message("Откройте настройки SnapTask в разделе «Приложения»")
}

private fun Context.message(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
