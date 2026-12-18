package com.snaptask.app.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.data.CategoriesRepository
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.data.preferences.ThemePreferences
import com.snaptask.app.domain.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val themePreferences: ThemePreferences,
    private val categoriesRepository: CategoriesRepository,
) : ViewModel() {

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
}
