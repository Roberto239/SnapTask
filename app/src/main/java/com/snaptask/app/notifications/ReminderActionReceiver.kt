package com.snaptask.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.ui.util.formatDateTime
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ReminderActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var tasksRepository: TasksRepository

    @Inject
    lateinit var notifications: ReminderNotifications

    @Inject
    lateinit var alarmScheduler: AlarmScheduler

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra(ReminderContract.EXTRA_TASK_ID, 0L)
        if (taskId == 0L) return

        val pendingResult = goAsync()
        scope.launch {
            try {
                when (intent.action) {
                    ReminderContract.ACTION_COMPLETE -> complete(taskId)
                    ReminderContract.ACTION_SNOOZE -> snooze(intent, taskId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun complete(taskId: Long) {
        notifications.cancel(taskId)
        val task = tasksRepository.getTask(taskId) ?: return

        val isRecurring = RecurrenceUnit.fromValue(task.task.recurrenceUnit) != RecurrenceUnit.NONE
        if (isRecurring) {
            // Текущее повторение уже сдвинуто на следующую дату — серия продолжается.
            alarmScheduler.cancelSnooze(taskId)
        } else {
            tasksRepository.setCompleted(taskId, completed = true)
        }
    }

    private suspend fun snooze(intent: Intent, taskId: Long) {
        notifications.cancel(taskId)
        val task = tasksRepository.getTask(taskId) ?: return
        if (task.task.isCompleted) return

        val title = intent.getStringExtra(ReminderContract.EXTRA_TITLE) ?: task.task.title
        val text = intent.getStringExtra(ReminderContract.EXTRA_TEXT)
            ?: task.task.dueAt?.let { "Срок: ${formatDateTime(it)}" }
            ?: "Напоминание SnapTask"

        alarmScheduler.scheduleSnooze(
            taskId = taskId,
            triggerAt = System.currentTimeMillis() + ReminderContract.SNOOZE_DELAY_MS,
            title = title,
            text = text,
        )
    }
}
