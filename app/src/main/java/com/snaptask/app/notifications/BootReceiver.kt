package com.snaptask.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var tasksRepository: TasksRepository

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val notifyOverdue = intent.action == Intent.ACTION_BOOT_COMPLETED
        val pendingResult = goAsync()
        scope.launch {
            try {
                tasksRepository.rescheduleAll(notifyOverdue = notifyOverdue)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
