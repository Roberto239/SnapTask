package com.snaptask.app.data

import androidx.room.withTransaction
import com.snaptask.app.data.local.AttachmentDao
import com.snaptask.app.data.local.AttachmentEntity
import com.snaptask.app.data.local.ChecklistDao
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.SnapTaskDatabase
import com.snaptask.app.data.local.TaskDao
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.ReminderSchedule
import com.snaptask.app.notifications.AlarmScheduler
import com.snaptask.app.notifications.ReminderNotifications
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

interface TasksRepository {
    fun observeTasks(): Flow<List<TaskWithCategory>>

    fun observeDeletedTasks(): Flow<List<TaskWithCategory>>

    fun observeTask(taskId: Long): Flow<TaskWithCategory?>

    suspend fun getTask(taskId: Long): TaskWithCategory?

    fun observeChecklist(taskId: Long): Flow<List<ChecklistItemEntity>>

    suspend fun updateDueAt(taskId: Long, dueAt: Long)

    fun observeAttachments(taskId: Long): Flow<List<AttachmentEntity>>

    suspend fun attachmentPaths(): Set<String>

    suspend fun refreshReminder(taskId: Long)

    suspend fun completeOccurrence(task: TaskEntity, completed: Boolean)

    suspend fun setCompleted(taskId: Long, completed: Boolean)

    suspend fun deleteTask(taskId: Long)

    suspend fun restoreTask(taskId: Long)

    suspend fun clearTrash()

    suspend fun setChecklistItemDone(itemId: Long, done: Boolean)

    suspend fun advanceRecurring(taskId: Long, nextDueAt: Long)

    suspend fun rescheduleAll(notifyOverdue: Boolean)
}

@Singleton
class OfflineTasksRepository @Inject constructor(
    private val database: SnapTaskDatabase,
    private val taskDao: TaskDao,
    private val checklistDao: ChecklistDao,
    private val attachmentDao: AttachmentDao,
    private val alarmScheduler: AlarmScheduler,
    private val reminderNotifications: ReminderNotifications,
    private val photos: PhotoStorage,
) : TasksRepository {

    override fun observeTasks(): Flow<List<TaskWithCategory>> = taskDao.observeTasks()

    override fun observeDeletedTasks(): Flow<List<TaskWithCategory>> =
        taskDao.observeDeletedTasks()

    override fun observeTask(taskId: Long): Flow<TaskWithCategory?> = taskDao.observeTask(taskId)

    override suspend fun getTask(taskId: Long): TaskWithCategory? = taskDao.getTask(taskId)

    override fun observeChecklist(taskId: Long): Flow<List<ChecklistItemEntity>> =
        checklistDao.observeForTask(taskId)

    override fun observeAttachments(taskId: Long): Flow<List<AttachmentEntity>> =
        attachmentDao.observeForTask(taskId)

    override suspend fun updateDueAt(taskId: Long, dueAt: Long) {
        taskDao.updateDueAt(taskId, dueAt, System.currentTimeMillis())
        taskDao.getTask(taskId)?.let { syncReminder(it.task) }
    }

    override suspend fun attachmentPaths(): Set<String> =
        attachmentDao.getAllUris().toSet() + taskDao.allVoicePaths()

    override suspend fun refreshReminder(taskId: Long) {
        val task = taskDao.getTask(taskId)?.task
        if (task != null) {
            syncReminder(task)
        } else {
            alarmScheduler.cancelAll(taskId)
            reminderNotifications.cancel(taskId)
        }
    }

    override suspend fun completeOccurrence(task: TaskEntity, completed: Boolean) {
        val next = if (completed && task.dueAt != null) {
            ReminderSchedule.nextOccurrenceSkippingCurrent(
                task.dueAt, RecurrenceUnit.fromValue(task.recurrenceUnit),
                recurrenceUntil = task.recurrenceUntil, yearAnchor = task.yearAnchor,
            )
        } else null
        if (next != null) {
            reminderNotifications.cancel(task.id)
            advanceRecurring(task.id, next)
        } else {
            setCompleted(task.id, completed)
        }
    }

    override suspend fun setCompleted(taskId: Long, completed: Boolean) {
        val now = System.currentTimeMillis()
        taskDao.setCompleted(
            id = taskId,
            completed = completed,
            completedAt = if (completed) now else null,
            now = now,
        )

        if (completed) {
            alarmScheduler.cancelAll(taskId)
            reminderNotifications.cancel(taskId)
        } else {
            taskDao.getTask(taskId)?.let { syncReminder(it.task) }
        }
    }

    override suspend fun deleteTask(taskId: Long) {
        taskDao.softDelete(taskId, System.currentTimeMillis())
        alarmScheduler.cancelAll(taskId)
        reminderNotifications.cancel(taskId)
    }

    override suspend fun restoreTask(taskId: Long) {
        taskDao.restore(taskId, System.currentTimeMillis())
        taskDao.getTask(taskId)?.let { syncReminder(it.task) }
    }

    override suspend fun clearTrash() {
        val removed = database.withTransaction {
            val before = attachmentPaths()
            taskDao.clearTrash()
            before - attachmentPaths()
        }
        removed.forEach {
            photos.delete(it)
            photos.deleteRecording(it)
        }
    }

    override suspend fun setChecklistItemDone(itemId: Long, done: Boolean) {
        database.withTransaction {
            checklistDao.setDone(itemId, done)
            taskDao.touchChecklist(itemId, System.currentTimeMillis())
        }
    }

    override suspend fun advanceRecurring(taskId: Long, nextDueAt: Long) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            taskDao.updateDueAt(taskId, nextDueAt, now)
            checklistDao.resetForTask(taskId)
        }
        alarmScheduler.cancelSnooze(taskId)
        alarmScheduler.cancelReminders(taskId)
        val task = taskDao.getTask(taskId)?.task ?: return
        if (task.isCompleted) return
        scheduleFutureReminders(task, nextDueAt, now)
    }

    override suspend fun rescheduleAll(notifyOverdue: Boolean) {
        val now = System.currentTimeMillis()
        val tasks = taskDao.getAllTasks()

        tasks.forEach { task -> alarmScheduler.cancelReminders(task.id) }

        tasks.forEach { task ->
            val isDeleted = task.deletedAt != null
            val dueAt = task.dueAt ?: return@forEach

            when {
                task.isCompleted || isDeleted -> Unit
                dueAt > now + ReminderSchedule.FUTURE_THRESHOLD_MS ->
                    scheduleFutureReminders(task, dueAt, now)
                notifyOverdue ->
                    alarmScheduler.scheduleReminder(
                        task.id,
                        now + ReminderSchedule.MIN_TRIGGER_DELAY_MS,
                    )
            }
        }
    }

    private fun syncReminder(task: TaskEntity) {
        reminderNotifications.cancel(task.id)
        alarmScheduler.cancelSnooze(task.id)
        alarmScheduler.cancelReminders(task.id)
        val now = System.currentTimeMillis()
        if (
            ReminderSchedule.shouldSchedule(
                dueAt = task.dueAt,
                isCompleted = task.isCompleted,
                isDeleted = task.deletedAt != null,
                now = now,
            )
        ) {
            scheduleFutureReminders(task, task.dueAt!!, now)
        } else {
            alarmScheduler.scheduleHeldRollover(task, now)
        }
    }

    private fun scheduleFutureReminders(task: TaskEntity, dueAt: Long, now: Long) {
        val offsets = ReminderOffsets.parse(task.reminderOffsets)
        ReminderSchedule.triggersFor(dueAt, offsets)
            .filter { it.triggerAt > now + ReminderSchedule.FUTURE_THRESHOLD_MS }
            .forEach { reminder ->
                alarmScheduler.scheduleReminder(
                    taskId = task.id,
                    triggerAt = reminder.triggerAt,
                    slot = reminder.slot,
                    offsetMinutes = reminder.offsetMinutes,
                )
            }
    }
}
