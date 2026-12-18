package com.snaptask.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.snaptask.app.domain.ReminderOffsets
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AlarmScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    private val alarmManager: AlarmManager =
        context.getSystemService(AlarmManager::class.java)

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    fun scheduleReminder(
        taskId: Long,
        triggerAt: Long,
        slot: Int = 0,
        offsetMinutes: Int = 0,
    ) {
        schedule(
            intent = reminderIntent(taskId, slot, offsetMinutes),
            requestCode = ReminderContract.reminderRequestCode(taskId, slot),
            triggerAt = triggerAt,
        )
    }

    fun cancelReminder(taskId: Long, slot: Int = 0) {
        cancel(
            intent = reminderIntent(taskId, slot),
            requestCode = ReminderContract.reminderRequestCode(taskId, slot),
        )
    }

    fun cancelReminders(taskId: Long) {
        for (slot in 0..ReminderOffsets.MAX_EXTRA_REMINDERS) {
            cancelReminder(taskId, slot)
        }
    }

    fun scheduleSnooze(
        taskId: Long,
        triggerAt: Long,
        title: String,
        text: String,
        slot: Int = 0,
    ) {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderContract.ACTION_SNOOZE_FIRE
            putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
            putExtra(ReminderContract.EXTRA_TITLE, title)
            putExtra(ReminderContract.EXTRA_TEXT, text)
            putExtra(ReminderContract.EXTRA_REMINDER_SLOT, slot)
        }
        schedule(
            intent = intent,
            requestCode = ReminderContract.snoozeRequestCode(taskId),
            triggerAt = triggerAt,
        )
    }

    fun cancelSnooze(taskId: Long) {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderContract.ACTION_SNOOZE_FIRE
        }
        cancel(
            intent = intent,
            requestCode = ReminderContract.snoozeRequestCode(taskId),
        )
    }

    fun cancelAll(taskId: Long) {
        cancelReminders(taskId)
        cancelSnooze(taskId)
    }

    private fun reminderIntent(
        taskId: Long,
        slot: Int = 0,
        offsetMinutes: Int = 0,
    ): Intent =
        Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderContract.ACTION_REMINDER
            putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
            putExtra(ReminderContract.EXTRA_REMINDER_SLOT, slot)
            putExtra(ReminderContract.EXTRA_REMINDER_OFFSET, offsetMinutes)
        }

    private fun schedule(intent: Intent, requestCode: Int, triggerAt: Long) {
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        try {
            if (canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent,
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent,
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent,
            )
        }
    }

    private fun cancel(intent: Intent, requestCode: Int) {
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        // Не вызываем pendingIntent.cancel(): иначе параллельное восстановление
        // расписания создаст второй токен и продублирует будильник.
        alarmManager.cancel(pendingIntent)
    }
}
