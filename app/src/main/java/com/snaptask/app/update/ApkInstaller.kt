package com.snaptask.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import com.snaptask.app.data.backup.LocalBackups
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow

private const val INSTALL_ACTION = "com.snaptask.app.update.INSTALL_RESULT"
private const val SESSION = "session"

internal data class ApkIdentity(
    val packageName: String,
    val versionName: String?,
    val sha256: String,
    val signers: Set<String>,
) {
    fun accepts(candidate: ApkIdentity, release: Release): Boolean =
        candidate.packageName == packageName &&
            candidate.versionName == release.versionName &&
            candidate.sha256 == release.apk.sha256 &&
            signers.isNotEmpty() && candidate.signers == signers
}

private fun PackageInfo.identity(apk: File? = null) = ApkIdentity(
    packageName,
    versionName,
    apk?.sha256().orEmpty(),
    // Compare the entire set of current APK signing certificates, not rotation history.
    signingInfo?.apkContentsSigners.orEmpty().map { Base64.getEncoder().encodeToString(it.toByteArray()) }.toSet(),
)

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

@Singleton
internal class ApkInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backups: LocalBackups,
) {
    private val manager get() = context.packageManager
    private val sessions get() = manager.packageInstaller
    private val prefs by lazy { context.getSharedPreferences("install-v1", Context.MODE_PRIVATE) }
    val confirmation = MutableStateFlow<Intent?>(null)
    val message = MutableStateFlow<String?>(null)
    val pending = MutableStateFlow(false)

    fun restore() {
        val id = prefs.getInt(SESSION, -1)
        if (id >= 0) {
            val info = sessions.getSessionInfo(id)
            if (info == null) {
                finish("Установка завершена. Проверьте текущую версию приложения.")
            } else if (!info.isCommitted) {
                abort()
            } else {
                pending.value = true
            }
        }
        message.value = prefs.getString("message", null)
    }

    fun canInstall() = manager.canRequestPackageInstalls()

    fun installedSha256(): String {
        val info = manager.getPackageInfo(context.packageName, 0)
        return File(checkNotNull(info.applicationInfo?.sourceDir)).sha256()
    }

    @Suppress("DEPRECATION")
    fun validate(apk: File, release: Release) {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = manager.getPackageInfo(context.packageName, flags).identity(
            File(checkNotNull(manager.getPackageInfo(context.packageName, 0).applicationInfo?.sourceDir)),
        )
        val candidate = manager.getPackageArchiveInfo(apk.absolutePath, flags)?.identity(apk)
        if (candidate == null || !installed.accepts(candidate, release)) {
            apk.delete()
            throw UpdateFailure("Пакет, название версии, хеш или подпись APK не совпадают. Установка отменена.")
        }
    }

    /** Called only after both the signed file digest and PackageManager identity have been checked. */
    suspend fun install(apk: File, release: Release) {
        if (pending.value) throw UpdateFailure("Дождитесь окончания предыдущей установки.")
        if (!canInstall()) throw UpdateFailure("Установка из этого источника не разрешена.")
        try {
            backups.beforeUpdate()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw UpdateFailure("Не удалось создать резервную копию. Установка отменена.")
        }
        val job = currentCoroutineContext()
        job.ensureActive()
        requireStorage(context.noBackupFilesDir, release.apk.size)
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(release.apk.size)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        val id = sessions.createSession(params)
        try {
            check(prefs.edit().putInt(SESSION, id).remove("message").commit())
            sessions.openSession(id).use { session ->
                stage(session, apk, release)
                // PackageInstaller supplies status and the system confirmation Intent as fill-in extras.
                val target = Intent(context, InstallResultReceiver::class.java).setAction(INSTALL_ACTION)
                    .putExtra(SESSION, id)
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val callback = PendingIntent.getBroadcast(
                    context, id, target, PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                job.ensureActive()
                pending.value = true
                message.value = "Ожидается подтверждение Android."
                session.commit(callback.intentSender)
            }
            // The session has its own verified copy.
            apk.delete()
        } catch (e: Exception) {
            runCatching { sessions.abandonSession(id) }
            finish("Установка прервана.")
            throw e
        }
    }

    /** The same copy and second digest check are exercised by the uncommitted QA session. */
    internal suspend fun stage(session: PackageInstaller.Session, apk: File, release: Release) {
        val job = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input ->
            session.openWrite("base.apk", 0L, release.apk.size).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    job.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                }
                session.fsync(output)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != release.apk.sha256) {
            apk.delete()
            throw UpdateFailure("Файл APK изменился. Установка отменена.")
        }
    }

    fun abort() {
        val id = prefs.getInt(SESSION, -1)
        if (id >= 0) runCatching { sessions.abandonSession(id) }
        finish("Установка отменена.")
    }

    fun receive(intent: Intent) {
        if (intent.action != INSTALL_ACTION) return
        val id = prefs.getInt(SESSION, -1)
        if (id < 0 || intent.getIntExtra(SESSION, -1) != id ||
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, id) != id
        ) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val action = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (action == null) {
                    abort()
                    return
                }
                // Launch only from a resumed settings screen, including on Android 14+.
                pending.value = true
                message.value = "Подтвердите установку в системном окне."
                confirmation.value = action
            }
            PackageInstaller.STATUS_SUCCESS -> finish("Обновление установлено.")
            PackageInstaller.STATUS_FAILURE_ABORTED -> finish("Установка отменена.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> finish("Недостаточно места для установки.")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> finish("Android запретил установку.")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> finish("Конфликт с установленным приложением.")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> finish("Обновление несовместимо с устройством.")
            PackageInstaller.STATUS_FAILURE_INVALID -> finish("Android отклонил файл APK.")
            else -> finish("Не удалось установить обновление.")
        }
    }

    private fun finish(result: String) {
        prefs.edit().remove(SESSION).putString("message", result).apply()
        confirmation.value = null
        message.value = result
        pending.value = false
    }
}

@AndroidEntryPoint
class InstallResultReceiver : BroadcastReceiver() {
    @Inject internal lateinit var installer: ApkInstaller

    override fun onReceive(context: Context, intent: Intent) {
        installer.receive(intent)
    }
}
