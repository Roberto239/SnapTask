package com.snaptask.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderSchedule
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {

    @Inject
    lateinit var tasksRepository: TasksRepository

    @Inject
    lateinit var notifications: ReminderNotifications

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
                    ReminderContract.ACTION_REMINDER -> showReminder(
                        taskId = taskId,
                        slot = intent.getIntExtra(ReminderContract.EXTRA_REMINDER_SLOT, 0),
                        offsetMinutes = intent.getIntExtra(ReminderContract.EXTRA_REMINDER_OFFSET, 0),
                    )
                    ReminderContract.ACTION_SNOOZE_FIRE -> showSnoozed(intent, taskId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun showReminder(taskId: Long, slot: Int, offsetMinutes: Int) {
        val task = tasksRepository.getTask(taskId) ?: return
        if (task.task.isCompleted) return

        notifications.showReminder(task, slot = slot, offsetMinutes = offsetMinutes)

        // Дополнительное напоминание приходит заранее и не сдвигает повторение:
        // серию двигает только основное напоминание в срок.
        if (slot != 0) return

        val recurrence = RecurrenceUnit.fromValue(task.task.recurrenceUnit)
        val dueAt = task.task.dueAt ?: return
        if (recurrence == RecurrenceUnit.NONE) return

        val next = ReminderSchedule.nextOccurrence(dueAt, recurrence) ?: return
        tasksRepository.advanceRecurring(taskId, next)
    }

    private suspend fun showSnoozed(intent: Intent, taskId: Long) {
        val task = tasksRepository.getTask(taskId)
        if (task == null || task.task.isCompleted) return

        val title = intent.getStringExtra(ReminderContract.EXTRA_TITLE)
            ?: task.task.title
        val text = intent.getStringExtra(ReminderContract.EXTRA_TEXT)
            ?: "Срок: ${task.task.dueAt?.let { com.snaptask.app.ui.util.formatDateTime(it) } ?: ""}"
        val slot = intent.getIntExtra(ReminderContract.EXTRA_REMINDER_SLOT, 0)

        notifications.showSnoozed(taskId, title, text, slot)
    }
}
