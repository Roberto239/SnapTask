package com.snaptask.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderSchedule
import com.snaptask.app.domain.SnoozePreset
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
                    ReminderContract.ACTION_COMPLETE -> complete(
                        taskId = taskId,
                        slot = intent.getIntExtra(ReminderContract.EXTRA_REMINDER_SLOT, 0),
                    )
                    ReminderContract.ACTION_SNOOZE -> snooze(intent, taskId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun complete(taskId: Long, slot: Int) {
        notifications.cancel(taskId)
        val task = tasksRepository.getTask(taskId) ?: return

        val recurrence = RecurrenceUnit.fromValue(task.task.recurrenceUnit)
        if (recurrence == RecurrenceUnit.NONE) {
            tasksRepository.setCompleted(taskId, completed = true)
            return
        }

        // Основное напоминание уже сдвинуло повторение на следующую дату —
        // серия продолжается, достаточно убрать отсрочку.
        alarmScheduler.cancelSnooze(taskId)
        if (slot == 0) return

        // Дополнительное напоминание пришло заранее: завершаем текущее
        // повторение и переносим задачу на следующее.
        val dueAt = task.task.dueAt ?: return
        val next = ReminderSchedule.nextOccurrenceSkippingCurrent(dueAt, recurrence) ?: return
        tasksRepository.advanceRecurring(taskId, next)
    }

    private suspend fun snooze(intent: Intent, taskId: Long) {
        notifications.cancel(taskId)
        val task = tasksRepository.getTask(taskId) ?: return
        if (task.task.isCompleted) return

        val title = intent.getStringExtra(ReminderContract.EXTRA_TITLE) ?: task.task.title
        val text = intent.getStringExtra(ReminderContract.EXTRA_TEXT)
            ?: task.task.dueAt?.let { "Срок: ${formatDateTime(it)}" }
            ?: "Напоминание SnapTask"
        val slot = intent.getIntExtra(ReminderContract.EXTRA_REMINDER_SLOT, 0)
        val preset = intent.getStringExtra(ReminderContract.EXTRA_SNOOZE_PRESET)
            ?.let { raw -> SnoozePreset.entries.firstOrNull { it.name == raw } }
            ?: SnoozePreset.TEN_MINUTES
        val triggerAt = ReminderSchedule.snoozeTarget(preset)

        alarmScheduler.scheduleSnooze(
            taskId = taskId,
            triggerAt = triggerAt,
            title = title,
            text = text,
            slot = slot,
        )
    }
}
