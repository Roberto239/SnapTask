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

    suspend fun saveTask(task: TaskEntity, checklist: List<ChecklistItemEntity>): Long

    suspend fun updateDueAt(taskId: Long, dueAt: Long)

    fun observeAttachments(taskId: Long): Flow<List<AttachmentEntity>>

    suspend fun replaceAttachment(taskId: Long, path: String)

    suspend fun clearAttachments(taskId: Long)

    suspend fun allAttachmentUris(): List<String>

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
) : TasksRepository {

    override fun observeTasks(): Flow<List<TaskWithCategory>> = taskDao.observeTasks()

    override fun observeDeletedTasks(): Flow<List<TaskWithCategory>> =
        taskDao.observeDeletedTasks()

    override fun observeTask(taskId: Long): Flow<TaskWithCategory?> = taskDao.observeTask(taskId)

    override suspend fun getTask(taskId: Long): TaskWithCategory? = taskDao.getTask(taskId)

    override fun observeChecklist(taskId: Long): Flow<List<ChecklistItemEntity>> =
        checklistDao.observeForTask(taskId)

    override suspend fun saveTask(
        task: TaskEntity,
        checklist: List<ChecklistItemEntity>,
    ): Long = database.withTransaction {
        val now = System.currentTimeMillis()
        val taskId = if (task.id == 0L) {
            taskDao.insert(task.copy(createdAt = now, updatedAt = now))
        } else {
            taskDao.update(task.copy(updatedAt = now))
            task.id
        }

        checklistDao.deleteForTask(taskId)
        checklistDao.insertAll(
            checklist.mapIndexed { index, item ->
                item.copy(id = 0, taskId = taskId, sortOrder = index)
            },
        )
        taskId
    }.also { taskId ->
        syncReminder(task.copy(id = taskId))
    }

    override fun observeAttachments(taskId: Long): Flow<List<AttachmentEntity>> =
        attachmentDao.observeForTask(taskId)

    override suspend fun updateDueAt(taskId: Long, dueAt: Long) {
        taskDao.updateDueAt(taskId, dueAt, System.currentTimeMillis())
        taskDao.getTask(taskId)?.let { syncReminder(it.task) }
    }

    override suspend fun replaceAttachment(taskId: Long, path: String) {
        database.withTransaction {
            attachmentDao.deleteForTask(taskId)
            attachmentDao.insert(AttachmentEntity(taskId = taskId, uri = path))
        }
    }

    override suspend fun clearAttachments(taskId: Long) {
        attachmentDao.deleteForTask(taskId)
    }

    override suspend fun allAttachmentUris(): List<String> = attachmentDao.getAllUris()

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
        taskDao.clearTrash()
    }

    override suspend fun setChecklistItemDone(itemId: Long, done: Boolean) {
        checklistDao.setDone(itemId, done)
    }

    override suspend fun advanceRecurring(taskId: Long, nextDueAt: Long) {
        val now = System.currentTimeMillis()
        taskDao.updateDueAt(taskId, nextDueAt, now)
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
