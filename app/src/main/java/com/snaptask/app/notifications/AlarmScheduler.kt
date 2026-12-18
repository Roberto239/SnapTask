package com.snaptask.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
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

    fun scheduleReminder(taskId: Long, triggerAt: Long) {
        schedule(
            intent = reminderIntent(taskId),
            requestCode = ReminderContract.reminderRequestCode(taskId),
            triggerAt = triggerAt,
        )
    }

    fun cancelReminder(taskId: Long) {
        cancel(
            intent = reminderIntent(taskId),
            requestCode = ReminderContract.reminderRequestCode(taskId),
        )
    }

    fun scheduleSnooze(
        taskId: Long,
        triggerAt: Long,
        title: String,
        text: String,
    ) {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderContract.ACTION_SNOOZE_FIRE
            putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
            putExtra(ReminderContract.EXTRA_TITLE, title)
            putExtra(ReminderContract.EXTRA_TEXT, text)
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
        cancelReminder(taskId)
        cancelSnooze(taskId)
    }

    private fun reminderIntent(taskId: Long): Intent =
        Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderContract.ACTION_REMINDER
            putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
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
