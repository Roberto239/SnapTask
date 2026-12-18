package com.snaptask.app.data

import com.snaptask.app.data.local.CategoryDao
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Singleton
class DefaultDataSeeder @Inject constructor(
    private val categoryDao: CategoryDao,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    fun seed() {
        scope.launch {
            if (categoryDao.count() == 0) {
                categoryDao.insertAll(DEFAULT_CATEGORIES)
            }
        }
    }

    private companion object {
        val DEFAULT_CATEGORIES = listOf(
            CategoryEntity(name = "Учёба", color = 0xFF326BE6, sortOrder = 0),
            CategoryEntity(name = "Работа", color = 0xFF9A56E3, sortOrder = 1),
            CategoryEntity(name = "Дом", color = 0xFF65CFAD, sortOrder = 2),
            CategoryEntity(name = "Покупки", color = 0xFFFFA24C, sortOrder = 3),
            CategoryEntity(name = "Финансы", color = 0xFFFF6B7A, sortOrder = 4),
        )
    }
}
