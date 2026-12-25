package com.snaptask.app

import android.app.Application
import com.snaptask.app.data.DefaultDataSeeder
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.backup.WeeklyBackupJob
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.ModelMemory
import com.snaptask.app.notifications.ReminderNotifications
import com.snaptask.app.notifications.ReminderCoordinator
import com.snaptask.app.ocr.OcrEngine
import com.snaptask.app.vlm.QwenEventEngine
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class SnapTaskApp : Application() {

    @Inject
    lateinit var dataSeeder: DefaultDataSeeder

    @Inject
    lateinit var reminderNotifications: ReminderNotifications

    @Inject
    lateinit var reminderCoordinator: ReminderCoordinator

    @Inject
    lateinit var tasksRepository: TasksRepository

    @Inject
    lateinit var photoStorage: PhotoStorage

    @Inject
    lateinit var qwenEngine: QwenEventEngine

    @Inject
    lateinit var ocrEngine: OcrEngine

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        reminderNotifications.createChannel()
        reminderCoordinator.start()
        WeeklyBackupJob.schedule(this)
        dataSeeder.seed()
        scope.launch {
            // ReminderCoordinator owns alarm restoration: calling rescheduleAll here would
            // cancel and recreate already pending deliveries during a cold start.
            runCatching {
                photoStorage.cleanupOrphans(tasksRepository.attachmentPaths())
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!ModelMemory.shouldReleaseOnTrim(level)) return
        releaseHeavyModels("trim:$level")
    }

    override fun onLowMemory() {
        super.onLowMemory()
        releaseHeavyModels("low-memory")
    }

    private fun releaseHeavyModels(reason: String) {
        qwenEngine.release(reason)
        ocrEngine.release(reason)
    }
}
