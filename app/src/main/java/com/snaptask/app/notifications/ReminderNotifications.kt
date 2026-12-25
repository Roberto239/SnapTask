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
import android.graphics.Bitmap
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.snaptask.app.MainActivity
import com.snaptask.app.R
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.data.local.AttachmentDao
import com.snaptask.app.data.local.ChecklistDao
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.ui.util.formatDateTime
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal fun Intent.reminderRef(): ReminderRef? {
    val id = getLongExtra(ReminderContract.EXTRA_TASK_ID, 0)
    if (id == 0L) return null
    val due = getLongExtra(ReminderContract.EXTRA_DUE, 0)
    return ReminderRef(
        id, due, getLongExtra(ReminderContract.EXTRA_EXPECTED_DUE, due),
        getIntExtra(ReminderContract.EXTRA_REMINDER_SLOT, 0),
    )
}

@Singleton
class ReminderNotifications @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val checklist: ChecklistDao,
    private val attachments: AttachmentDao,
    private val photos: PhotoStorage,
    private val store: ReminderStore,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        try {
            manager.createNotificationChannels(
                listOf(
                    NotificationChannel(ReminderContract.CHANNEL_ID, "Напоминания", NotificationManager.IMPORTANCE_HIGH)
                        .apply {
                            description = "Сроки задач, отсрочки и повторы"
                            enableVibration(true)
                        },
                    NotificationChannel(ReminderContract.PIN_CHANNEL_ID, "Ближайшая задача", NotificationManager.IMPORTANCE_LOW)
                        .apply {
                            setSound(null, null)
                            enableVibration(false)
                            setShowBadge(false)
                        },
                    NotificationChannel(ReminderContract.MORNING_CHANNEL_ID, "План на утро", NotificationManager.IMPORTANCE_DEFAULT),
                ),
            )
        } catch (_: RuntimeException) {
            store.record(ReminderEvent.FAILED)
        }
    }

    internal fun enabled(): Boolean = runCatching {
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled()
    }.getOrDefault(false)

    internal fun channelEnabled(id: String = ReminderContract.CHANNEL_ID): Boolean = runCatching {
        (manager.getNotificationChannel(id)?.importance ?: NotificationManager.IMPORTANCE_NONE) >
            NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    fun showReminder(task: TaskWithCategory, slot: Int = 0, offsetMinutes: Int = 0) {
        val due = task.task.dueAt ?: return
        val ref = ReminderRef(task.task.id, due, slot = slot)
        render(ref, task.task.title, body(task.task, ref, offsetMinutes, null))
    }

    fun showSnoozed(taskId: Long, title: String, text: String, slot: Int = 0) {
        render(ReminderRef(taskId, 0, slot = slot), title, text)
    }

    internal suspend fun post(
        task: TaskEntity,
        ref: ReminderRef,
        offset: Int = 0,
        header: String? = null,
        quiet: Boolean = false,
    ): Boolean {
        // A missing or corrupt attachment must never suppress the reminder.
        val items = optional { checklist.observeForTask(task.id).first() }.orEmpty()
        val thumbnail = optional {
            val image = attachments.getForTask(task.id).firstOrNull {
                it.mimeType.startsWith("image/") && photos.isOwnedPhoto(File(it.uri).canonicalFile)
            }
            image?.let { photos.loadBitmap(it.uri, maxDimension = 96) }
        }
        return render(ref, task.title, body(task, ref, offset, header), items, thumbnail, quiet)
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        withTimeoutOrNull(1_500L) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun body(task: TaskEntity, ref: ReminderRef, offset: Int, header: String?) = buildList {
        if (header != null) add(header)
        if (ref.slot != 0 && offset > 0) add("Напоминание ${ReminderOffsets.labelLower(offset)} до срока")
        add("Срок: ${formatDateTime(ref.due)}")
        if (task.notes.isNotBlank()) add(task.notes.trim().take(2_000))
    }.joinToString("\n")

    private fun render(
        ref: ReminderRef,
        title: String,
        text: String,
        items: List<ChecklistItemEntity> = emptyList(),
        thumbnail: Bitmap? = null,
        quiet: Boolean = false,
    ): Boolean {
        val builder = base(ReminderContract.CHANNEL_ID)
            .setContentTitle(title)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openTask(ref.taskId))
            .setAutoCancel(true)
            .setAllowSystemGeneratedContextualActions(false)
        if (quiet) builder.setSilent(true).setOnlyAlertOnce(true)
        if (thumbnail != null) builder.setLargeIcon(thumbnail)
        val expanded = if (items.isEmpty()) {
            text
        } else {
            val done = items.count { it.isDone }
            builder.setProgress(items.size, done, false)
            val preview = items.take(4).joinToString("\n") {
                (if (it.isDone) "✓ " else "○ ") + it.text.take(120)
            }
            "Выполнено $done из ${items.size}\n$preview\n$text"
        }
        builder.setContentText(expanded.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .addAction(action(ref, ReminderContract.ACTION_COMPLETE, "Готово"))
            .addAction(action(ref, ReminderContract.ACTION_OPTIONS, if (items.isEmpty()) "Отложить" else "Список · позже"))
            .addAction(action(ref, ReminderContract.ACTION_LISTEN, "Прослушать"))
        return publish("task:${ref.taskId}", 0, builder.build())
    }

    private fun action(ref: ReminderRef, name: String, label: String): NotificationCompat.Action {
        val broadcast = name == ReminderContract.ACTION_COMPLETE
        val target = if (broadcast) ReminderActionReceiver::class.java else ReminderActionsActivity::class.java
        val intent = Intent(context, target).apply {
            action = name
            identifier = "${ref.taskId}:${ref.due}:${ref.expectedDue}:${ref.slot}"
            putExtra(ReminderContract.EXTRA_TASK_ID, ref.taskId)
            putExtra(ReminderContract.EXTRA_DUE, ref.due)
            putExtra(ReminderContract.EXTRA_EXPECTED_DUE, ref.expectedDue)
            putExtra(ReminderContract.EXTRA_REMINDER_SLOT, ref.slot)
            if (!broadcast) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = if (broadcast) PendingIntent.getBroadcast(context, 0, intent, FLAGS)
        else PendingIntent.getActivity(context, 0, intent, FLAGS)
        return NotificationCompat.Action.Builder(0, label, pending).setAuthenticationRequired(true).build()
    }

    private fun base(channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(0xFF326BE6.toInt())
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setShowWhen(false)

    private fun openTask(id: Long? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            if (id != null) {
                action = ReminderContract.ACTION_OPEN_TASK
                identifier = id.toString()
                putExtra(ReminderContract.EXTRA_TASK_ID, id)
            }
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, 0, intent, FLAGS)
    }

    internal fun pin(task: TaskEntity?) {
        val due = task?.dueAt
        if (task == null || due == null || due <= System.currentTimeMillis()) {
            dismiss("pin")
            return
        }
        val notification = base(ReminderContract.PIN_CHANNEL_ID)
            .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
            .setTimeoutAfter((due - System.currentTimeMillis()).coerceAtLeast(1L))
            .setContentTitle(task.title).setContentText("Ближайшая задача · ${formatDateTime(due)}")
            .setContentIntent(openTask(task.id)).build()
        publish("pin", 0, notification)
    }

    internal fun morning(summary: TodaySummary): Boolean {
        val body = summary.lines.joinToString("\n", limit = 12, truncated = "…")
        return publish(
            "morning", 0, base(ReminderContract.MORNING_CHANNEL_ID)
                .setContentTitle("${summary.title}:")
                .setContentText(summary.lines.first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openTask()).setAutoCancel(true).build(),
        )
    }

    internal fun cancelMorning() = dismiss("morning")

    internal fun test(run: ReminderTestRun) = publish(
        "test", run.index, base(ReminderContract.CHANNEL_ID)
            .setContentTitle("Проверка напоминаний · ${run.index} из ${run.count}")
            .setContentText("Тестовое напоминание SnapTask")
            .setContentIntent(openTask()).setAutoCancel(true).build(),
    )

    internal fun clearTests() {
        for (i in 1..ReminderTestRun.SERIES_SIZE) dismiss("test", i)
    }

    fun cancel(taskId: Long) {
        dismiss("task:$taskId")
        // Existing notifications posted before the upgrade were untagged.
        runCatching { manager.cancel(taskId.toInt()) }
    }

    private fun dismiss(tag: String, id: Int = 0) {
        runCatching { manager.cancel(tag, id) }.onFailure { store.record(ReminderEvent.CANCEL_FAILED) }
    }

    @SuppressLint("MissingPermission")
    private fun publish(tag: String, id: Int, notification: Notification): Boolean {
        if (!enabled() || !channelEnabled(notification.channelId)) {
            store.record(ReminderEvent.BLOCKED)
            return false
        }
        return try {
            manager.notify(tag, id, notification)
            store.record(ReminderEvent.POSTED)
            true
        } catch (_: RuntimeException) {
            // Permission may be revoked between checking it and entering the system service.
            store.record(ReminderEvent.FAILED)
            false
        }
    }

    private companion object {
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
