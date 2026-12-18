package com.snaptask.app.di

import com.snaptask.app.data.CategoriesRepository
import com.snaptask.app.data.OfflineCategoriesRepository
import com.snaptask.app.data.OfflineTasksRepository
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.ocr.OcrEngine
import com.snaptask.app.ocr.OnnxOcrEngine
import com.snaptask.app.vlm.QwenEventEngine
import com.snaptask.app.vlm.VlmEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindTasksRepository(impl: OfflineTasksRepository): TasksRepository

    @Binds
    @Singleton
    abstract fun bindCategoriesRepository(impl: OfflineCategoriesRepository): CategoriesRepository

    @Binds
    @Singleton
    abstract fun bindOcrEngine(impl: OnnxOcrEngine): OcrEngine

    @Binds
    @Singleton
    abstract fun bindVlmEngine(impl: QwenEventEngine): VlmEngine
}
