package com.snaptask.app.data

import androidx.room.withTransaction
import com.snaptask.app.data.local.AttachmentEntity
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.SnapTaskDatabase
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.TaskTitleValidator
import com.snaptask.app.study.StudySchedule
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An explicit merge keeps the original title, notes, alarms, checklist state and any existing photo. */
data class TaskWrite(
    val task: TaskEntity,
    val checklist: List<ChecklistItemEntity>,
    val photoPath: String?,
    val previous: TaskEntity? = null,
    val merge: Boolean = false,
)

data class UndoNotice(val token: Long, val message: String)

@Singleton
class TaskEdits @Inject constructor(
    private val db: SnapTaskDatabase,
    private val files: PhotoStorage,
    private val tasks: TasksRepository,
) {
    private data class Snapshot(
        val task: TaskEntity,
        val list: List<ChecklistItemEntity>,
        val photos: List<AttachmentEntity>,
    )
    private data class Change(val before: Snapshot?, val after: Snapshot)

    private val lock = Mutex()
    private var recent = emptyList<Change>()
    private var serial = 0L
    private val _notice = MutableStateFlow<UndoNotice?>(null)
    val notice = _notice.asStateFlow()

    private suspend fun snapshot(id: Long): Snapshot? {
        val task = db.taskDao().getTask(id)?.task ?: return null
        return Snapshot(task, db.checklistDao().getForTask(id), db.attachmentDao().getForTask(id))
    }

    // Keep external file and alarm operations out of the Room transaction. Once the user confirms,
    // a navigation change must not leave a committed row without its file or its alarms.
    suspend fun save(writes: List<TaskWrite>, copyPhotos: Boolean = false) =
        withContext(Dispatchers.IO + NonCancellable) {
            lock.withLock {
                require(writes.size in 1..StudySchedule.MAX_ENTRIES)
                val changedIds = writes.mapNotNull { it.previous?.id }
                require(changedIds.distinct().size == changedIds.size) { "Одна задача выбрана дважды" }
                val copies = mutableListOf<File>()
                val changes = try {
                    val prepared = writes.map { edit ->
                        require(TaskTitleValidator.isValid(edit.task.title)) { "Проверьте название" }
                        val photo = edit.photoPath
                        if (copyPhotos && photo != null) {
                            val source = File(photo)
                            require(files.isOwnedPhoto(source) && source.isFile) { "Фото недоступно" }
                            edit.copy(photoPath = files.importBackupPhoto(source).also(copies::add).path)
                        } else edit
                    }
                    db.withTransaction { prepared.map { write(it) } }
                } catch (e: Exception) {
                    copies.forEach(File::delete)
                    throw e
                }
                val used = changes.flatMap { it.after.photos }.map { it.uri }.toSet()
                copies.filter { it.path !in used }.forEach(File::delete)
                // A new save supersedes the previous undo notice, so its old "before" files can
                // never be restored again and must not linger as orphans.
                val superseded = recent.mapNotNull { it.before }
                recent = changes
                if (superseded.isNotEmpty()) cleanup(superseded)
                val message = when {
                    changes.size > 1 -> "Сохранено напоминаний: ${changes.size}"
                    changes.single().before != null -> "Задача обновлена"
                    else -> "Задача создана"
                }
                val alarmsOk = refresh(changes)
                _notice.value = UndoNotice(++serial, if (alarmsOk) message else "$message. Проверьте напоминания")
            }
        }

    private suspend fun write(edit: TaskWrite): Change {
        val old = edit.previous?.let { snapshot(it.id) }
        check(old?.task == edit.previous) { "Задача изменилась. Откройте её заново" }
        val now = System.currentTimeMillis()
        val merging = edit.merge && old != null
        val task = if (merging) {
            val original = checkNotNull(old).task
            original.copy(
                notes = mergeText(original.notes, edit.task.notes),
                recognizedText = mergeText(original.recognizedText, edit.task.recognizedText),
                durationMinutes = original.durationMinutes ?: edit.task.durationMinutes,
                categoryId = original.categoryId ?: edit.task.categoryId,
            )
        } else edit.task
        val row = task.copy(
            id = old?.task?.id ?: 0L,
            syncId = old?.task?.syncId ?: task.syncId,
            title = TaskTitleValidator.normalize(task.title),
            createdAt = old?.task?.createdAt ?: now,
            updatedAt = now,
        )
        val id = if (old == null) db.taskDao().insert(row) else {
            db.taskDao().update(row)
            row.id
        }
        val items = if (merging) {
            val existing = checkNotNull(old).list
            val seen = existing.mapTo(mutableSetOf()) { it.text.trim().lowercase() }
            existing + edit.checklist.filter { seen.add(it.text.trim().lowercase()) }
        } else edit.checklist
        db.checklistDao().deleteForTask(id)
        db.checklistDao().insertAll(items.mapIndexed { index, item ->
            item.copy(id = 0, taskId = id, sortOrder = index)
        })
        val oldPhoto = old?.photos?.firstOrNull()?.uri
        if (oldPhoto != edit.photoPath && !(merging && oldPhoto != null)) {
            db.attachmentDao().deleteForTask(id)
            edit.photoPath?.let { db.attachmentDao().insert(AttachmentEntity(taskId = id, uri = it)) }
        }
        return Change(old, checkNotNull(snapshot(id)))
    }

    suspend fun undo(token: Long): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            if (_notice.value?.token != token) return@withLock false
            val changes = recent
            val reverted = db.withTransaction {
                // Never undo a user's later edit, checklist notification or recurring alarm.
                if (changes.any { snapshot(it.after.task.id) != it.after }) return@withTransaction false
                changes.forEach { change ->
                    val id = change.after.task.id
                    val before = change.before
                    if (before == null) {
                        db.taskDao().deleteById(id)
                    } else {
                        db.taskDao().update(before.task)
                        db.checklistDao().deleteForTask(id)
                        db.checklistDao().insertAll(before.list)
                        db.attachmentDao().deleteForTask(id)
                        before.photos.forEach { db.attachmentDao().insert(it) }
                    }
                }
                true
            }
            if (reverted) refresh(changes)
            clear(reverted)
            reverted
        }
    }

    suspend fun dismiss(token: Long) = withContext(Dispatchers.IO) {
        lock.withLock { if (_notice.value?.token == token) clear(false) }
    }

    private suspend fun clear(undone: Boolean) {
        val obsolete = recent.mapNotNull { if (undone) it.after else it.before }
        recent = emptyList()
        _notice.value = null
        cleanup(obsolete)
    }

    private suspend fun cleanup(rows: List<Snapshot>) {
        if (rows.isEmpty()) return
        val referenced = tasks.attachmentPaths()
        rows.forEach { row ->
            row.photos.filterNot { it.uri in referenced }.forEach { files.delete(it.uri) }
            row.task.voicePath?.takeUnless { it in referenced }?.let(files::deleteRecording)
        }
    }

    private suspend fun refresh(changes: List<Change>): Boolean {
        var ok = true
        for (change in changes) {
            runCatching { tasks.refreshReminder(change.after.task.id) }.onFailure { ok = false }
        }
        return ok
    }

    private fun mergeText(old: String, extra: String): String = when {
        extra.isBlank() || old.contains(extra.trim(), ignoreCase = true) -> old
        old.isBlank() -> extra
        else -> "${old.trimEnd()}\n${extra.trim()}"
    }
}
