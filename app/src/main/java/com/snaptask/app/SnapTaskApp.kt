package com.snaptask.app

import android.app.Application
import com.snaptask.app.data.DefaultDataSeeder
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.notifications.ReminderNotifications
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
    lateinit var tasksRepository: TasksRepository

    @Inject
    lateinit var photoStorage: PhotoStorage

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        reminderNotifications.createChannel()
        dataSeeder.seed()
        scope.launch {
            tasksRepository.rescheduleAll(notifyOverdue = false)
            runCatching {
                photoStorage.cleanupOrphans(tasksRepository.allAttachmentUris().toSet())
            }
        }
    }
}
