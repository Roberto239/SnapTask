package com.snaptask.app.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.data.CategoriesRepository
import com.snaptask.app.data.backup.BackupService
import com.snaptask.app.data.backup.LocalBackups
import com.snaptask.app.data.backup.SnapshotKind
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.data.preferences.ThemePreferences
import com.snaptask.app.domain.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val themePreferences: ThemePreferences,
    private val categoriesRepository: CategoriesRepository,
    private val backupService: BackupService,
    private val backups: LocalBackups,
) : ViewModel() {

    val snapshots = backups.snapshots

    init {
        viewModelScope.launch { backups.reload() }
    }

    fun snapshotNow() = runBackupTask {
        backups.save(SnapshotKind.WEEKLY)
        _backupMessage.value = "Локальная копия с вложениями сохранена"
    }

    fun restoreLocal(kind: SnapshotKind) = runBackupTask {
        val result = backups.restore(kind)
        _backupMessage.value = "Восстановлено задач: ${result.tasks}, фото: ${result.photos}"
    }

    val themeMode: StateFlow<ThemeMode> = themePreferences.themeMode.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ThemeMode.DARK,
    )

    val categories: StateFlow<List<CategoryEntity>> = categoriesRepository.observeCategories()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    private val _backupMessage = MutableStateFlow<String?>(null)
    val backupMessage: StateFlow<String?> = _backupMessage.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            themePreferences.setThemeMode(mode)
        }
    }

    fun addCategory(name: String, color: Long) {
        viewModelScope.launch {
            categoriesRepository.addCategory(name, color)
        }
    }

    fun deleteCategory(categoryId: Long) {
        viewModelScope.launch {
            categoriesRepository.deleteCategory(categoryId)
        }
    }

    fun exportBackup(uri: Uri) {
        runBackupTask {
            val output = withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "w")
            } ?: error("не удалось открыть файл")
            output.use { stream ->
                val result = backupService.export(stream)
                _backupMessage.value =
                    "Копия сохранена: задач — ${result.tasks}, категорий — ${result.categories}"
            }
        }
    }

    fun importBackup(uri: Uri) {
        runBackupTask {
            val input = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)
            } ?: error("не удалось открыть файл")
            input.use { stream ->
                val result = backups.importExternal(stream)
                _backupMessage.value =
                    "Копия восстановлена: задач — ${result.tasks}, категорий — ${result.categories}, " +
                        "фото — ${result.photos}"
            }
        }
    }

    fun exportIcs(uri: Uri) {
        runBackupTask {
            val output = withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "w")
            } ?: error("не удалось открыть файл")
            val count = backupService.exportIcs(output)
            _backupMessage.value = "В календарь выгружено событий: $count"
        }
    }

    private fun runBackupTask(block: suspend () -> Unit) {
        if (_backupBusy.value) return
        viewModelScope.launch {
            _backupBusy.value = true
            _backupMessage.value = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _backupMessage.value = "Ошибка: ${e.message ?: "не удалось выполнить операцию"}"
            } finally {
                _backupBusy.value = false
            }
        }
    }
}
