package com.snaptask.app.data

import androidx.room.withTransaction
import com.snaptask.app.data.local.CategoryDao
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.data.local.SnapTaskDatabase
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

interface CategoriesRepository {
    fun observeCategories(): Flow<List<CategoryEntity>>

    suspend fun addCategory(name: String, color: Long)

    suspend fun deleteCategory(categoryId: Long)
}

@Singleton
class OfflineCategoriesRepository @Inject constructor(
    private val database: SnapTaskDatabase,
    private val categoryDao: CategoryDao,
) : CategoriesRepository {

    override fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    override suspend fun addCategory(name: String, color: Long) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val nextOrder = categoryDao.count()
        categoryDao.insert(
            CategoryEntity(
                name = trimmed,
                color = color,
                sortOrder = nextOrder,
            ),
        )
    }

    override suspend fun deleteCategory(categoryId: Long) {
        database.withTransaction {
            categoryDao.clearTasksCategory(categoryId)
            categoryDao.deleteById(categoryId)
        }
    }
}
