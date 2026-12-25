package com.snaptask.app.data.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.snaptask.app.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class SnapshotKind(val label: String) {
    WEEKLY("Еженедельная"), UPDATE("До обновления"), IMPORT("До импорта"),
}

@Singleton
class LocalBackups @Inject constructor(
    @ApplicationContext context: Context,
    private val service: BackupService,
) {
    private val directory = File(context.noBackupFilesDir, "recovery")
    private val lock = Mutex()
    private val _snapshots = MutableStateFlow<Map<SnapshotKind, Long>>(emptyMap())
    val snapshots = _snapshots.asStateFlow()

    suspend fun beforeUpdate() = save(SnapshotKind.UPDATE)

    suspend fun reload() = withContext(Dispatchers.IO) {
        _snapshots.value = SnapshotKind.entries.mapNotNull { kind ->
            file(kind).takeIf { it.isFile }?.let { kind to it.lastModified() }
        }.toMap()
    }

    suspend fun save(kind: SnapshotKind) = withContext(Dispatchers.IO) {
        lock.withLock { saveLocked(kind) }
    }

    suspend fun importExternal(input: InputStream): BackupImportResult = withContext(Dispatchers.IO) {
        lock.withLock { service.import(input) { saveLocked(SnapshotKind.IMPORT) } }
    }

    private suspend fun saveLocked(kind: SnapshotKind) {
        directory.mkdirs()
        val temp = File.createTempFile("snapshot-", ".part", directory)
        try {
            temp.outputStream().use { service.export(it, includeMedia = true) }
            Files.move(
                temp.toPath(), file(kind).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
            reload()
        } finally {
            temp.delete()
        }
    }

    suspend fun restore(kind: SnapshotKind): BackupImportResult = withContext(Dispatchers.IO) {
        lock.withLock { file(kind).inputStream().use { service.import(it) } }
    }

    private fun file(kind: SnapshotKind) = File(directory, "${kind.name}.zip")
}

@AndroidEntryPoint
class WeeklyBackupJob : JobService() {
    @Inject lateinit var backups: LocalBackups
    @Inject @ApplicationScope lateinit var scope: CoroutineScope
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = scope.launch {
            val retry = try {
                backups.save(SnapshotKind.WEEKLY)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 875321

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, WeeklyBackupJob::class.java))
                .setPeriodic(TimeUnit.DAYS.toMillis(7))
                .setRequiresStorageNotLow(true)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(job) }
        }
    }
}
