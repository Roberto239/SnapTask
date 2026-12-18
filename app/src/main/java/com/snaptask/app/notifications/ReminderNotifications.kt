package com.snaptask.app.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.snaptask.app.MainActivity
import com.snaptask.app.R
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.SnoozePreset
import com.snaptask.app.ui.util.formatDateTime
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderNotifications @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            ReminderContract.CHANNEL_ID,
            "Напоминания",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Напоминания о задачах SnapTask"
            enableVibration(true)
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    fun showReminder(
        task: TaskWithCategory,
        slot: Int = 0,
        offsetMinutes: Int = 0,
    ) {
        val dueAt = task.task.dueAt ?: return
        val notes = task.task.notes.trim()
        val dueText = "Срок: ${formatDateTime(dueAt)}"
        val header = if (slot != 0 && offsetMinutes > 0) {
            "Напоминание ${ReminderOffsets.labelLower(offsetMinutes)} до срока"
        } else {
            null
        }
        val text = buildList {
            header?.let(::add)
            add(dueText)
            if (notes.isNotEmpty()) add(notes)
        }.joinToString("\n")

        notify(
            taskId = task.task.id,
            title = task.task.title,
            text = text,
            dueAt = dueAt,
            slot = slot,
        )
    }

    fun showSnoozed(
        taskId: Long,
        title: String,
        text: String,
        slot: Int = 0,
    ) {
        notify(
            taskId = taskId,
            title = title,
            text = text,
            dueAt = System.currentTimeMillis(),
            slot = slot,
        )
    }

    fun cancel(taskId: Long) {
        NotificationManagerCompat.from(context).cancel(notificationId(taskId))
    }

    @SuppressLint("MissingPermission")
    private fun notify(taskId: Long, title: String, text: String, dueAt: Long, slot: Int) {
        if (!hasNotificationPermission()) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ReminderContract.ACTION_OPEN_TASK
            putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId(taskId),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val completeIntent = PendingIntent.getBroadcast(
            context,
            actionRequestCode(taskId, ACTION_COMPLETE),
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderContract.ACTION_COMPLETE
                putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
                putExtra(ReminderContract.EXTRA_REMINDER_SLOT, slot)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, ReminderContract.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setColor(0xFF326BE6.toInt())
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setShowWhen(false)
            .setContentIntent(contentIntent)
            .setWhen(dueAt)

        // Android показывает до трёх кнопок действия: гибкая отсрочка и завершение.
        val snoozeActions = listOf(
            SnoozePreset.ONE_HOUR to ACTION_SNOOZE_HOUR,
            SnoozePreset.EVENING to ACTION_SNOOZE_EVENING,
        )
        snoozeActions.forEach { (preset, actionCode) ->
            builder.addAction(
                0,
                preset.label,
                snoozeIntent(taskId, title, text, slot, preset, actionCode),
            )
        }
        builder.addAction(0, "Выполнено", completeIntent)

        val notification: Notification = builder.build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId(taskId), notification)
        } catch (_: SecurityException) {
            // Разрешение могли отозвать между проверкой и публикацией.
        }
    }

    private fun snoozeIntent(
        taskId: Long,
        title: String,
        text: String,
        slot: Int,
        preset: SnoozePreset,
        actionCode: Int,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        actionRequestCode(taskId, actionCode),
        Intent(context, ReminderActionReceiver::class.java).apply {
            action = ReminderContract.ACTION_SNOOZE
            putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
            putExtra(ReminderContract.EXTRA_TITLE, title)
            putExtra(ReminderContract.EXTRA_TEXT, text)
            putExtra(ReminderContract.EXTRA_REMINDER_SLOT, slot)
            putExtra(ReminderContract.EXTRA_SNOOZE_PRESET, preset.name)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun notificationId(taskId: Long): Int = taskId.toInt()

    private fun actionRequestCode(taskId: Long, actionCode: Int): Int =
        (taskId * 8L + actionCode).toInt()

    private companion object {
        const val ACTION_COMPLETE = 0
        const val ACTION_SNOOZE_HOUR = 1
        const val ACTION_SNOOZE_EVENING = 2
    }
}
