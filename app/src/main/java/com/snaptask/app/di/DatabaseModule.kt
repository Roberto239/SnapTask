package com.snaptask.app.di

import android.content.Context
import androidx.room.Room
import com.snaptask.app.data.local.AttachmentDao
import com.snaptask.app.data.local.CategoryDao
import com.snaptask.app.data.local.ChecklistDao
import com.snaptask.app.data.local.SNAP_TASK_MIGRATIONS
import com.snaptask.app.data.local.SnapTaskDatabase
import com.snaptask.app.data.local.TaskDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): SnapTaskDatabase =
        Room.databaseBuilder(context, SnapTaskDatabase::class.java, "snaptask.db")
            .addMigrations(*SNAP_TASK_MIGRATIONS)
            .build()

    @Provides
    fun provideTaskDao(database: SnapTaskDatabase): TaskDao = database.taskDao()

    @Provides
    fun provideCategoryDao(database: SnapTaskDatabase): CategoryDao = database.categoryDao()

    @Provides
    fun provideChecklistDao(database: SnapTaskDatabase): ChecklistDao = database.checklistDao()

    @Provides
    fun provideAttachmentDao(database: SnapTaskDatabase): AttachmentDao =
        database.attachmentDao()
}
