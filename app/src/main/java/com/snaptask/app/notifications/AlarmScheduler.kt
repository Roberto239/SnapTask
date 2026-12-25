package com.snaptask.app.notifications

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.ReminderOffsets
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android removes exact alarms and kills the process when exact access is revoked.
 * Register an independently identified inexact backup while access is still granted.
 * The first delivery cancels its sibling; the journal also rejects an in-flight duplicate.
 */
internal fun scheduleSafely(
    triggerAt: Long,
    exactAllowed: Boolean,
    exact: (Long) -> Unit,
    inexact: (Long) -> Unit,
): ReminderEvent {
    if (exactAllowed && runCatching { exact(triggerAt) }.isSuccess) {
        return if (runCatching { inexact(triggerAt + 60_000L) }.isSuccess) {
            ReminderEvent.EXACT
        } else {
            ReminderEvent.BACKUP_FAILED
        }
    }
    return if (runCatching { inexact(triggerAt) }.isSuccess) {
        ReminderEvent.INEXACT
    } else {
        ReminderEvent.SCHEDULE_FAILED
    }
}

@Singleton
class AlarmScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: ReminderStore,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExactAlarms(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        runCatching { alarms.canScheduleExactAlarms() }.getOrDefault(false)

    fun scheduleReminder(taskId: Long, triggerAt: Long, slot: Int = 0, offsetMinutes: Int = 0) {
        schedule(
            intent(ReminderContract.ACTION_REMINDER, taskId, slot)
                .putExtra(ReminderContract.EXTRA_REMINDER_OFFSET, offsetMinutes),
            ReminderContract.reminderRequestCode(taskId, slot),
            triggerAt,
        )
    }

    internal fun scheduleRollover(id: Long, due: Long, value: Rollover) {
        // Use the ordinary main alarm identity so edits and deletions cancel this as well.
        schedule(
            intent(ReminderContract.ACTION_REMINDER, id)
                .putExtra(ReminderContract.EXTRA_DUE, due)
                .putExtra(ReminderContract.EXTRA_EXPECTED_DUE, value.next)
                .putExtra(ReminderContract.EXTRA_REMINDER_SLOT, value.reminder.slot)
                .putExtra(ReminderContract.EXTRA_REMINDER_OFFSET, value.reminder.offsetMinutes),
            ReminderContract.reminderRequestCode(id),
            value.reminder.triggerAt,
        )
    }

    /**
     * A delivered recurring task with a checklist is held on its current occurrence until the
     * first alarm of the next one. Editing the task cancels its alarms, so re-arm that rollover
     * instead of leaving the held occurrence without any future reminder.
     */
    internal fun scheduleHeldRollover(task: TaskEntity, now: Long) {
        val due = task.dueAt ?: return
        if (task.isCompleted || task.deletedAt != null) return
        if (!store.delivery(task.id, due).skip(0)) return
        val value = task.rollover(now) ?: return
        scheduleRollover(task.id, due, value)
    }

    fun cancelReminder(taskId: Long, slot: Int = 0) {
        cancel(intent(ReminderContract.ACTION_REMINDER, taskId, slot), ReminderContract.reminderRequestCode(taskId, slot))
    }

    fun cancelReminders(taskId: Long) {
        for (slot in 0..ReminderOffsets.MAX_EXTRA_REMINDERS) cancelReminder(taskId, slot)
    }

    /** Compatibility entry point; content is always reloaded from Room at delivery time. */
    @Suppress("UNUSED_PARAMETER")
    fun scheduleSnooze(taskId: Long, triggerAt: Long, title: String, text: String, slot: Int = 0) {
        scheduleFollowUp(FollowUp(ReminderRef(taskId, 0, slot = slot), triggerAt))
    }

    internal fun scheduleFollowUp(value: FollowUp): Boolean {
        val id = value.ref.taskId
        store.setFollowUp(id, value)
        return schedule(
            intent(ReminderContract.ACTION_SNOOZE_FIRE, id)
                .putExtra(ReminderContract.EXTRA_REMINDER_SLOT, value.ref.slot),
            ReminderContract.snoozeRequestCode(id),
            value.at,
        )
    }

    fun cancelSnooze(taskId: Long) {
        store.setFollowUp(taskId, null)
        cancel(intent(ReminderContract.ACTION_SNOOZE_FIRE, taskId), ReminderContract.snoozeRequestCode(taskId))
    }

    fun cancelAll(taskId: Long) {
        cancelReminders(taskId)
        cancelSnooze(taskId)
        store.forget(taskId)
    }

    internal fun scheduleGlobal(action: String, at: Long): Boolean =
        schedule(intent(action, 0), 0, at)

    internal fun cancelGlobal(action: String) = cancel(intent(action, 0), 0)

    // filterEquals ignores extras. The full Long id and slot must survive request-code collisions.
    private fun intent(actionName: String, id: Long, slot: Int = 0): Intent =
        Intent(context, ReminderReceiver::class.java).apply {
            action = actionName
            identifier = "$id:$slot"
            putExtra(ReminderContract.EXTRA_TASK_ID, id)
            putExtra(ReminderContract.EXTRA_REMINDER_SLOT, slot)
        }

    private fun backup(intent: Intent) = Intent(intent).apply { identifier = "${intent.identifier}:backup" }

    @SuppressLint("ScheduleExactAlarm")
    private fun schedule(intent: Intent, code: Int, at: Long): Boolean {
        intent.putExtra(ReminderContract.EXTRA_TRIGGER, at)
        fun token(value: Intent) = PendingIntent.getBroadcast(
            context, code, value, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val result = scheduleSafely(
            at,
            canScheduleExactAlarms(),
            exact = { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it, token(intent)) },
            inexact = { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it, token(backup(intent))) },
        )
        store.record(result)
        return result != ReminderEvent.SCHEDULE_FAILED
    }

    private fun cancel(intent: Intent, code: Int) {
        // Include pre-upgrade tokens, which lacked identifiers. Do not invalidate the token:
        // a racing reschedule may already have obtained it from PendingIntent.getBroadcast.
        listOf(intent, backup(intent), Intent(intent).apply { identifier = null }).forEach {
            try {
                val token = PendingIntent.getBroadcast(
                    context, code, it, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                if (token != null) alarms.cancel(token)
            } catch (_: RuntimeException) {
                store.record(ReminderEvent.CANCEL_FAILED)
            }
        }
    }
}
