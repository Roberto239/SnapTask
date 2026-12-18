package com.snaptask.app.data.backup

import android.content.Context
import androidx.room.withTransaction
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.AttachmentDao
import com.snaptask.app.data.local.AttachmentEntity
import com.snaptask.app.data.local.CategoryDao
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.data.local.ChecklistDao
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.SnapTaskDatabase
import com.snaptask.app.data.local.TaskDao
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.notifications.AlarmScheduler
import com.snaptask.app.notifications.ReminderNotifications
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BackupExportResult(
    val tasks: Int,
    val categories: Int,
    val checklistItems: Int,
    val photos: Int,
)

data class BackupImportResult(
    val tasks: Int,
    val categories: Int,
    val checklistItems: Int,
    val photos: Int,
)

/**
 * Локальная резервная копия: zip с backup.json и фотографиями. Всё происходит
 * офлайн, через потоки SAF-документа, который выбрал пользователь.
 */
@Singleton
class BackupService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: SnapTaskDatabase,
    private val taskDao: TaskDao,
    private val categoryDao: CategoryDao,
    private val checklistDao: ChecklistDao,
    private val attachmentDao: AttachmentDao,
    private val photoStorage: PhotoStorage,
    private val alarmScheduler: AlarmScheduler,
    private val reminderNotifications: ReminderNotifications,
    private val tasksRepository: TasksRepository,
) {

    suspend fun export(output: OutputStream): BackupExportResult = withContext(Dispatchers.IO) {
        val categories = categoryDao.getAll()
        val tasks = taskDao.getAllTasks()
        val checklist = checklistDao.getAll()
        val attachments = attachmentDao.getAll()

        val archived = ArrayList<Pair<AttachmentEntity, String>>()
        val files = LinkedHashMap<String, File>()
        attachments.forEach { attachment ->
            val file = File(attachment.uri)
            if (file.isFile && photoStorage.isOwnedPhoto(file)) {
                val name = "${BackupArchive.PHOTO_PREFIX}att_${attachment.id}_${archived.size}.jpg"
                archived += attachment to name
                files[name] = file
            }
        }

        val payload = BackupPayload(
            exportedAt = System.currentTimeMillis(),
            categories = categories.map { category ->
                BackupCategory(
                    id = category.id,
                    name = category.name,
                    color = category.color,
                    sortOrder = category.sortOrder,
                )
            },
            tasks = tasks.map { task ->
                BackupTask(
                    id = task.id,
                    title = task.title,
                    notes = task.notes,
                    categoryId = task.categoryId,
                    priority = task.priority,
                    isCompleted = task.isCompleted,
                    completedAt = task.completedAt,
                    dueAt = task.dueAt,
                    createdAt = task.createdAt,
                    updatedAt = task.updatedAt,
                    recognizedText = task.recognizedText,
                    recurrenceUnit = task.recurrenceUnit,
                    reminderOffsets = task.reminderOffsets,
                    deletedAt = task.deletedAt,
                )
            },
            checklist = checklist.map { item ->
                BackupChecklistItem(
                    taskId = item.taskId,
                    text = item.text,
                    isDone = item.isDone,
                    sortOrder = item.sortOrder,
                )
            },
            attachments = archived.map { (attachment, name) ->
                BackupAttachment(
                    taskId = attachment.taskId,
                    file = name,
                    mimeType = attachment.mimeType,
                    createdAt = attachment.createdAt,
                )
            },
        )

        BackupArchive.write(output, payload, files)
        BackupExportResult(
            tasks = tasks.size,
            categories = categories.size,
            checklistItems = checklist.size,
            photos = archived.size,
        )
    }

    suspend fun import(input: InputStream): BackupImportResult = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "backup_import_${System.currentTimeMillis()}")
        tempDir.mkdirs()
        try {
            val parsed = BackupArchive.read(input, tempDir)
            val payload = validate(parsed.payload)

            val oldTasks = taskDao.getAllTasks()
            val oldPhotos = attachmentDao.getAllUris()
            val copiedPhotos = ArrayList<File>()
            try {
                val taskIds = payload.tasks.mapTo(HashSet()) { it.id }
                val newAttachmentEntities = ArrayList<AttachmentEntity>()
                payload.attachments.forEach { attachment ->
                    if (attachment.taskId !in taskIds) return@forEach
                    val source = parsed.photos[attachment.file] ?: return@forEach
                    if (!source.isFile) return@forEach
                    val target = photoStorage.importBackupPhoto(source)
                    copiedPhotos += target
                    newAttachmentEntities += AttachmentEntity(
                        taskId = attachment.taskId,
                        uri = target.absolutePath,
                        mimeType = attachment.mimeType,
                        createdAt = attachment.createdAt,
                    )
                }

                val newTaskEntities = payload.tasks.map { task ->
                    TaskEntity(
                        id = task.id,
                        title = task.title,
                        notes = task.notes,
                        categoryId = task.categoryId,
                        priority = task.priority,
                        isCompleted = task.isCompleted,
                        completedAt = task.completedAt,
                        dueAt = task.dueAt,
                        createdAt = task.createdAt,
                        updatedAt = task.updatedAt,
                        recognizedText = task.recognizedText,
                        recurrenceUnit = task.recurrenceUnit,
                        reminderOffsets = task.reminderOffsets,
                        deletedAt = task.deletedAt,
                    )
                }
                val newCategories = payload.categories.map { category ->
                    CategoryEntity(
                        id = category.id,
                        name = category.name,
                        color = category.color,
                        sortOrder = category.sortOrder,
                    )
                }
                val newChecklist = payload.checklist
                    .filter { it.taskId in taskIds }
                    .map { item ->
                        ChecklistItemEntity(
                            id = 0,
                            taskId = item.taskId,
                            text = item.text,
                            isDone = item.isDone,
                            sortOrder = item.sortOrder,
                        )
                    }

                database.withTransaction {
                    attachmentDao.deleteAll()
                    checklistDao.deleteAll()
                    taskDao.deleteAll()
                    categoryDao.deleteAll()
                    if (newCategories.isNotEmpty()) categoryDao.insertAllReplacing(newCategories)
                    if (newTaskEntities.isNotEmpty()) taskDao.insertAllReplacing(newTaskEntities)
                    if (newChecklist.isNotEmpty()) checklistDao.insertAll(newChecklist)
                    newAttachmentEntities.forEach { attachmentDao.insert(it) }
                }

                // Старые будильники и уведомления могли остаться от задач,
                // которых больше нет в базе.
                oldTasks.forEach { task ->
                    alarmScheduler.cancelAll(task.id)
                    reminderNotifications.cancel(task.id)
                }
                val newPhotoPaths = newAttachmentEntities.mapTo(HashSet()) { it.uri }
                oldPhotos.forEach { path ->
                    if (path !in newPhotoPaths) photoStorage.delete(path)
                }

                tasksRepository.rescheduleAll(notifyOverdue = false)
                BackupImportResult(
                    tasks = newTaskEntities.size,
                    categories = newCategories.size,
                    checklistItems = newChecklist.size,
                    photos = newAttachmentEntities.size,
                )
            } catch (e: Exception) {
                copiedPhotos.forEach { file -> file.delete() }
                throw e
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    suspend fun exportIcs(output: OutputStream, now: Long = System.currentTimeMillis()): Int =
        withContext(Dispatchers.IO) {
            val tasks = taskDao.getAllTasks()
            val ics = IcsExporter.export(tasks, now)
            output.use { stream ->
                stream.write(ics.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            tasks.count { it.deletedAt == null && !it.isCompleted && it.dueAt != null }
        }

    private fun validate(payload: BackupPayload): BackupPayload {
        val categoryIds = HashSet<Long>()
        val categoryNames = HashSet<String>()
        payload.categories.forEach { category ->
            require(categoryIds.add(category.id)) { "Повторяющийся id категории: ${category.id}" }
            require(categoryNames.add(category.name)) { "Повторяющееся имя категории: ${category.name}" }
        }
        val taskIds = HashSet<Long>()
        payload.tasks.forEach { task ->
            require(taskIds.add(task.id)) { "Повторяющийся id задачи: ${task.id}" }
            require(task.categoryId == null || task.categoryId in categoryIds) {
                "Задача «${task.title}» ссылается на неизвестную категорию"
            }
        }
        payload.checklist.forEach { item ->
            require(item.taskId in taskIds) { "Пункт чек-листа ссылается на неизвестную задачу" }
        }
        payload.attachments.forEach { attachment ->
            require(attachment.taskId in taskIds) { "Фото ссылается на неизвестную задачу" }
        }
        return payload
    }
}
