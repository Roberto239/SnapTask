package com.snaptask.app.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.BuildConfig
import com.snaptask.app.ai.AiSettingsCard
import com.snaptask.app.data.backup.SnapshotKind
import com.snaptask.app.domain.ThemeMode
import com.snaptask.app.notifications.ReminderSettingsCard
import com.snaptask.app.update.UpdateSettingsCard
import com.snaptask.app.ui.util.formatDateTime
import com.snaptask.app.ui.components.NotificationSettingsCard
import com.snaptask.app.ui.components.SnapOutlinedButton
import com.snaptask.app.ui.components.snapFieldColors
import com.snaptask.app.ui.components.snapHeaderSurface
import com.snaptask.app.ui.theme.WallpaperPreview
import com.snaptask.app.ui.theme.themeSwatchBrush
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val CATEGORY_COLORS = listOf(
    0xFF326BE6,
    0xFF9A56E3,
    0xFF65CFAD,
    0xFFFFA24C,
    0xFFFF6B7A,
    0xFF5B8DF6,
    0xFFFFC857,
    0xFF8E97AD,
)

private val CATEGORY_COLOR_NAMES = listOf(
    "синий",
    "фиолетовый",
    "мятный",
    "оранжевый",
    "розовый",
    "голубой",
    "жёлтый",
    "серый",
)

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val backupBusy by viewModel.backupBusy.collectAsStateWithLifecycle()
    val backupMessage by viewModel.backupMessage.collectAsStateWithLifecycle()
    val snapshots by viewModel.snapshots.collectAsStateWithLifecycle()
    var pendingRestore by remember { mutableStateOf<SnapshotKind?>(null) }
    var showAddCategory by remember { mutableStateOf(false) }
    var showWallpaperPicker by remember { mutableStateOf(false) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(viewModel::exportBackup) }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) pendingImportUri = uri }
    val exportIcsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/calendar"),
    ) { uri -> uri?.let(viewModel::exportIcs) }

    pendingRestore?.let { kind ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Восстановить копию?") },
            text = { Text("Копия «${kind.label}» заменит задачи, категории, чек-листы и вложения на телефоне.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    viewModel.restoreLocal(kind)
                }) { Text("Заменить") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Отмена") } },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Настройки",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.snapHeaderSurface(),
        )
        AiSettingsCard()
        UpdateSettingsCard()
        Text(
            text = "Тема оформления",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.snapHeaderSurface(),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                ThemeMode.baseThemes.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setThemeMode(mode) }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                        )
                        Box(
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(26.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(themeSwatchBrush(mode)),
                        )
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    }
                }
            }
        }

        Text(
            text = "Обои",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.snapHeaderSurface(),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(width = 62.dp, height = 104.dp)
                            .clip(RoundedCornerShape(14.dp)),
                    ) {
                        if (themeMode.isWallpaper) {
                            WallpaperPreview(mode = themeMode, modifier = Modifier.fillMaxSize())
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(themeSwatchBrush(themeMode)),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .padding(start = 14.dp)
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (themeMode.isWallpaper) themeMode.label else "Без обоев",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (themeMode.isWallpaper) {
                                "Обои применены. Нажмите «Выбрать обои», чтобы полистать и сменить."
                            } else {
                                "Космические и фотообои — 12 вариантов с предпросмотром."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = { showWallpaperPicker = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Выбрать обои")
                }
            }
        }

        NotificationSettingsCard()
        ReminderSettingsCard()

        Text(
            text = "Резервная копия",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.snapHeaderSurface(),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Раз в неделю и перед обновлением сохраняется локальная копия с вложениями. " +
                        "В экспортируемый ZIP входят задачи, распознанный текст, категории и чек-листы без фото и аудио.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                snapshots.forEach { (kind, time) ->
                    SnapOutlinedButton(
                        onClick = { pendingRestore = kind },
                        enabled = !backupBusy,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Восстановить · ${kind.label} · ${formatDateTime(time)}") }
                }
                SnapOutlinedButton(
                    onClick = viewModel::snapshotNow,
                    enabled = !backupBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Обновить локальную копию") }
                Button(
                    onClick = { exportBackupLauncher.launch(backupFileName("zip")) },
                    enabled = !backupBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Экспортировать резервную копию")
                }
                SnapOutlinedButton(
                    onClick = {
                        importBackupLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/octet-stream",
                            ),
                        )
                    },
                    enabled = !backupBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Импортировать резервную копию")
                }
                SnapOutlinedButton(
                    onClick = { exportIcsLauncher.launch(icsFileName()) },
                    enabled = !backupBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Выгрузить задачи в календарь (.ics)")
                }
                if (backupBusy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Выполняется…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                backupMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Text(
            text = "Категории",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.snapHeaderSurface(),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                categories.forEach { category ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .background(Color(category.color), CircleShape),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = category.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { viewModel.deleteCategory(category.id) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Удалить категорию",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (categories.isEmpty()) {
                    Text(
                        text = "Категорий пока нет.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                SnapOutlinedButton(
                    onClick = { showAddCategory = true },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Добавить категорию")
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "О приложении",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "SnapTask ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Kotlin · Jetpack Compose · Room · Hilt",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Приватность",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Голос и распознавание текста работают на телефоне. Онлайн-анализ с вашего согласия " +
                        "отправляет выбранному сервису текст и, если разрешено, снимок без метаданных.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showAddCategory) {
        AddCategoryDialog(
            onDismiss = { showAddCategory = false },
            onAdd = { name, color ->
                viewModel.addCategory(name, color)
                showAddCategory = false
            },
        )
    }

    if (showWallpaperPicker) {
        WallpaperPickerDialog(
            selected = themeMode,
            onSelect = viewModel::setThemeMode,
            onDismiss = { showWallpaperPicker = false },
        )
    }

    pendingImportUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("Импорт резервной копии") },
            text = {
                Text(
                    "Текущие задачи, категории, чек-листы и вложения будут заменены содержимым архива. " +
                        "Внешний ZIP SnapTask 1.5.0 не содержит фото и аудио. После проверки архива " +
                        "сохраним текущие данные с вложениями вместо прежней копии «До импорта». Продолжить?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingImportUri = null
                        viewModel.importBackup(uri)
                    },
                ) {
                    Text("Заменить")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) {
                    Text("Отмена")
                }
            },
        )
    }
}

private fun backupFileName(extension: String): String {
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return "snaptask-backup-$stamp.$extension"
}

private fun icsFileName(): String {
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return "snaptask-$stamp.ics"
}

@Composable
private fun AddCategoryDialog(
    onDismiss: () -> Unit,
    onAdd: (String, Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(CATEGORY_COLORS.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая категория") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    placeholder = { Text("Например, Спорт") },
                    singleLine = true,
                    colors = snapFieldColors(),
                )
                Text(
                    text = "Цвет",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CATEGORY_COLORS.chunked(4).forEach { rowColors ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            rowColors.forEach { candidate ->
                                val selected = candidate == color
                                val colorName = CATEGORY_COLOR_NAMES.getOrNull(
                                    CATEGORY_COLORS.indexOf(candidate),
                                ) ?: "цвет"
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .selectable(
                                            selected = selected,
                                            role = Role.RadioButton,
                                            onClick = { color = candidate },
                                        )
                                        .semantics { contentDescription = "Цвет: $colorName" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .border(
                                                if (selected) 2.dp else 1.dp,
                                                if (selected) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.outline
                                                },
                                                CircleShape,
                                            )
                                            .padding(5.dp)
                                            .background(Color(candidate), CircleShape),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(name, color) },
                enabled = name.isNotBlank(),
            ) {
                Text("Добавить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        },
    )
}
