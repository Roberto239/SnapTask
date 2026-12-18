package com.snaptask.app.di

import android.content.Context
import androidx.room.Room
import com.snaptask.app.data.local.AttachmentDao
import com.snaptask.app.data.local.CategoryDao
import com.snaptask.app.data.local.ChecklistDao
import com.snaptask.app.data.local.MIGRATION_1_2
import com.snaptask.app.data.local.MIGRATION_2_3
import com.snaptask.app.data.local.MIGRATION_3_4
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
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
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
