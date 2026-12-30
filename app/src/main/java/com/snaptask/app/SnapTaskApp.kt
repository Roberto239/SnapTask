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
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import com.snaptask.app.vlm.QwenEventEngine
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
        scope.launch(Dispatchers.Default) { restoreDailyUpdateCheck() }
        dataSeeder.seed()
        scope.launch {
            // ReminderCoordinator owns alarm restoration: calling rescheduleAll here would
            // cancel and recreate already pending deliveries during a cold start.
            runCatching {
                photoStorage.cleanupOrphans(tasksRepository.attachmentPaths())
            }
        }
    }

    /** Android drops JobScheduler jobs on APK replacement; restore the user's daily check. */
    private fun restoreDailyUpdateCheck() {
        if (!getSharedPreferences("updates-v1", MODE_PRIVATE).getBoolean("daily", false)) return
        val scheduler = getSystemService(JobScheduler::class.java) ?: return
        val jobId = 0x534E4150 // UpdateCatalog.JOB_ID
        if (scheduler.getPendingJob(jobId) != null) return
        val spec = JobInfo.Builder(jobId, ComponentName(this, com.snaptask.app.update.UpdateCheckJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setPeriodic(24L * 3600 * 1000)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(spec) }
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
