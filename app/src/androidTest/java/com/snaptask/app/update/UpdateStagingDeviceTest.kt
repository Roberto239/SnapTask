package com.snaptask.app.update

import android.content.ContextWrapper
import android.content.pm.PackageInstaller
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.SnapTaskApp
import com.snaptask.app.benchmarkActivity
import com.snaptask.app.data.backup.BackupService
import com.snaptask.app.data.backup.LocalBackups
import com.snaptask.app.data.local.SnapTaskDatabase
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.notifications.AlarmScheduler
import com.snaptask.app.notifications.ReminderStore
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Two different QA builds. Never commit the session or replace the real catalog or snapshot. */
class UpdateStagingDeviceTest {
    @Test fun stageAnotherBuildOfSameVersion() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(ctx.packageName == "com.snaptask.app.testbed")
        val hash = requireNotNull(InstrumentationRegistry.getArguments().getString("sha256"))
        require(Regex("[0-9a-f]{64}").matches(hash))
        val app = ctx.applicationContext as SnapTaskApp
        val input = File(app.cacheDir, "qa-update-input.apk")
        require(input.isFile)
        val work = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "staging").toFile()
        val sandbox = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = work
        }
        val db = Room.inMemoryDatabaseBuilder(app, SnapTaskDatabase::class.java).build()
        try {
            benchmarkActivity().use {
                runBlocking {
                    val service = BackupService(app, db, db.taskDao(), db.categoryDao(), db.checklistDao(),
                        db.attachmentDao(), app.photoStorage, AlarmScheduler(app, ReminderStore(app)),
                        app.reminderNotifications, app.tasksRepository)
                    val backups = LocalBackups(sandbox, service)
                    val installer = ApkInstaller(sandbox, backups)
                    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
                    val release = fixture(requireNotNull(version), hash, input.length())
                    assertNotEquals(installer.installedSha256(), hash)
                    val downloads = Downloads(sandbox)
                    input.copyTo(downloads.file(release.apk))
                    val file = downloads.obtain(release.apk, input.length(), true, {}, {})
                    installer.validate(file, release)
                    db.taskDao().insert(TaskEntity(title = "Staging sample"))
                    backups.beforeUpdate()
                    ZipFile(File(work, "recovery/UPDATE.zip")).use { zip ->
                        val entry = requireNotNull(zip.getEntry("backup.json"))
                        assertTrue(zip.getInputStream(entry).bufferedReader().use { reader ->
                            reader.readText().contains("Staging sample")
                        })
                    }
                    val sessions = app.packageManager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                    params.setAppPackageName(app.packageName)
                    params.setSize(release.apk.size)
                    val id = sessions.createSession(params)
                    try {
                        sessions.openSession(id).use { session ->
                            installer.stage(session, file, release)
                            assertTrue("base.apk" in session.names)
                        }
                    } finally {
                        sessions.abandonSession(id)
                    }
                    if (!installer.canInstall()) {
                        val failure = runCatching { installer.install(file, release) }.exceptionOrNull()
                        assertTrue(failure is UpdateFailure && failure.reason.contains("не разрешена"))
                    }
                }
            }
        } finally {
            db.close()
            work.deleteRecursively()
        }
    }

    private fun fixture(version: String, hash: String, size: Long): Release {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val json = """{"versionName":"$version","apkUrl":"https://github.com/$REPOSITORY/releases/download/qa/$hash.apk",
            "size":$size,"sha256":"$hash","changelog":"QA","aiConfig":{"promptVersion":1,"models":["openrouter/free"]},"packs":[]}"""
        val bytes = json.toByteArray()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(bytes)
            sign()
        }
        val encoder = Base64.getEncoder()
        val envelope = JSONObject().put("payload", encoder.encodeToString(bytes))
            .put("signature", encoder.encodeToString(signature))
        return SignedIndex.read(envelope.toString().toByteArray(), pair.public.encoded)
    }
}
