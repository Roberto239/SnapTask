package com.snaptask.app.notifications

import android.Manifest
import android.annotation.SuppressLint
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

    fun showReminder(task: TaskWithCategory) {
        val dueAt = task.task.dueAt ?: return
        val notes = task.task.notes.trim()
        val dueText = "Срок: ${formatDateTime(dueAt)}"
        val text = if (notes.isEmpty()) dueText else "$dueText\n$notes"

        notify(
            taskId = task.task.id,
            title = task.task.title,
            text = text,
            dueAt = dueAt,
        )
    }

    fun showSnoozed(taskId: Long, title: String, text: String) {
        notify(
            taskId = taskId,
            title = title,
            text = text,
            dueAt = System.currentTimeMillis(),
        )
    }

    fun cancel(taskId: Long) {
        NotificationManagerCompat.from(context).cancel(notificationId(taskId))
    }

    @SuppressLint("MissingPermission")
    private fun notify(taskId: Long, title: String, text: String, dueAt: Long) {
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
            notificationId(taskId),
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderContract.ACTION_COMPLETE
                putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context,
            notificationId(taskId) + 1,
            Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderContract.ACTION_SNOOZE
                putExtra(ReminderContract.EXTRA_TASK_ID, taskId)
                putExtra(ReminderContract.EXTRA_TITLE, title)
                putExtra(ReminderContract.EXTRA_TEXT, text)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, ReminderContract.CHANNEL_ID)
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
            .addAction(0, "Отложить 10 мин", snoozeIntent)
            .addAction(0, "Выполнено", completeIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId(taskId), notification)
        } catch (_: SecurityException) {
            // Разрешение могли отозвать между проверкой и публикацией.
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun notificationId(taskId: Long): Int = taskId.toInt()
}
