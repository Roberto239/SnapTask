package com.snaptask.app.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.AtomicFile
import com.snaptask.app.ai.AiConfig
import com.snaptask.app.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val JOB_ID = 0x534E4150

@Singleton
internal class UpdateCatalog @Inject constructor(@param:ApplicationContext private val context: Context) {
    val release = MutableStateFlow<Release?>(null)
    val checking = MutableStateFlow(false)
    val prefs by lazy { context.getSharedPreferences("updates-v1", Context.MODE_PRIVATE) }
    private val index by lazy { AtomicFile(File(context.noBackupFilesDir, "signed-update.json")) }
    private val pin by lazy {
        runCatching { context.assets.open(PIN_PATH).use { it.readBytes() } }
            .getOrNull()?.takeIf { it.size in 64..256 }
    }
    private val checkLock = Mutex()
    private var loaded = false
    private var cachedDigest = ""

    @Synchronized
    fun cached(): Release? {
        if (!loaded) {
            loaded = true
            val key = pin ?: return null
            val bytes = runCatching { index.readFully() }.getOrNull()
            if (bytes != null) {
                cachedDigest = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                release.value = runCatching { SignedIndex.read(bytes, key) }.getOrNull()
            }
        }
        return release.value
    }

    fun aiConfig(): AiConfig = cached()?.aiConfig ?: AiConfig()

    fun configured() = pin != null

    suspend fun checkNow(): Release = withContext(Dispatchers.IO) {
        checkLock.withLock {
            checking.value = true
            try {
                val key = pin ?: throw UpdateFailure("В этой сборке не установлен открытый ключ обновлений.")
                // A background job can be the first call after process death, before Settings opens.
                cached()
                val bytes = fetchIndex()
                currentCoroutineContext().ensureActive()
                val next = SignedIndex.read(bytes, key)
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                val seen = prefs.getStringSet("seen-catalog", emptySet()).orEmpty()
                if (isCatalogReplay(digest, cachedDigest, seen)) {
                    throw UpdateFailure("Устаревший или противоречивый выпуск отклонён.")
                }
                val output = index.startWrite()
                try {
                    output.write(bytes)
                    index.finishWrite(output)
                } catch (e: Exception) {
                    index.failWrite(output)
                    throw e
                }
                release.value = next
                cachedDigest = digest
                prefs.edit().putStringSet("seen-catalog", seen + digest).apply()
                next
            } finally {
                checking.value = false
            }
        }
    }

    fun setDaily(enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (enabled) {
            if (!configured()) throw UpdateFailure("Открытый ключ обновлений отсутствует.")
            val service = ComponentName(context, UpdateCheckJob::class.java)
            val spec = JobInfo.Builder(JOB_ID, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(24L * 3600 * 1000)
                .setPersisted(true)
                .build()
            if (scheduler.schedule(spec) != JobScheduler.RESULT_SUCCESS) {
                throw UpdateFailure("Не удалось запланировать проверку.")
            }
        } else {
            scheduler.cancel(JOB_ID)
        }
        prefs.edit().putBoolean("daily", enabled).apply()
    }
}

/** Only the signed catalogue is fetched in the background. Downloads and installation need a tap. */
@AndroidEntryPoint
class UpdateCheckJob : JobService() {
    @Inject internal lateinit var catalog: UpdateCatalog
    @Inject @ApplicationScope lateinit var scope: CoroutineScope
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch(Dispatchers.Main.immediate) {
            try {
                if (catalog.prefs.getBoolean("daily", false)) catalog.checkNow()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last verified release; the next scheduled check will try again.
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    override fun onDestroy() {
        work?.cancel()
        super.onDestroy()
    }
}
