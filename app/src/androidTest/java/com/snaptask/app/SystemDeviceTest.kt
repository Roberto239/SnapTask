package com.snaptask.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.audio.OfflineSpeech
import com.snaptask.app.notifications.*
import com.snaptask.app.voice.GigaAmSpeechRecognizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Explicit opt-in. Hardware checks must never run on production or read tasks. */
class SystemDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as SnapTaskApp

    @Before fun isolatedOnly() {
        assumeTrue(instrumentation.targetContext.packageName == "com.snaptask.app.testbed")
        assumeTrue(InstrumentationRegistry.getArguments().getString("hardware") == "true")
    }

    private fun host(label: String) = benchmarkActivity().onActivity {
        it.setContentView(TextView(it).apply {
            text = "SnapTask QA\n$label"
            gravity = android.view.Gravity.CENTER
            textSize = 20f
        })
    }

    @Test fun cameraFrame() {
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.CAMERA))
        host("Проверка камеры без сохранения снимка").use { scene ->
            val provider = ProcessCameraProvider.getInstance(app).get(12, TimeUnit.SECONDS)
            val camera = ImageCapture.Builder().setFlashMode(ImageCapture.FLASH_MODE_OFF).build()
            val done = CountDownLatch(1)
            var validFrame = false
            try {
                scene.onActivity { activity ->
                    provider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, camera)
                    camera.takePicture(ContextCompat.getMainExecutor(activity), object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            image.use { validFrame = it.width > 0 && it.height > 0 && it.planes.isNotEmpty() }
                            done.countDown()
                        }
                        override fun onError(exception: ImageCaptureException) { done.countDown() }
                    })
                }
                assertTrue(done.await(15, TimeUnit.SECONDS) && validFrame)
            } finally {
                scene.onActivity { provider.unbind(camera) }
            }
        }
    }

    @Test fun microphoneStartAndCancel() {
        host("Проверка микрофона без сохранения звука").use {
            val engine = GigaAmSpeechRecognizer(app)
            var ready = false
            val result = runBlocking {
                engine.recognize(onReady = {
                    ready = true
                    // Exercise live AudioRecord and cancellation without transcribing ambient speech.
                    android.os.Handler(app.mainLooper).postDelayed({ engine.cancel() }, 350)
                }, onPartial = {}, onDecoding = { fail("Unexpected transcription") })
            }
            assertTrue(ready && result.isEmpty())
        }
    }

    @Test fun russianSpeech() {
        host("Проверка локального озвучивания").use {
            val speaker = OfflineSpeech(app)
            try {
                instrumentation.runOnMainSync { speaker.speak("Проверка напоминаний завершена.") }
                val start = SystemClock.elapsedRealtime()
                while (speaker.active && SystemClock.elapsedRealtime() - start < 20_000) Thread.sleep(100)
                assertNull(speaker.error)
                assertFalse(speaker.active)
                assertTrue(SystemClock.elapsedRealtime() - start > 400)
            } finally {
                instrumentation.runOnMainSync { speaker.stop() }
            }
        }
    }

    @Test fun tileServicesAndToken() {
        for (service in listOf(PhotoTileService::class.java, VoiceTileService::class.java, TodayTileService::class.java)) {
            val info = app.packageManager.getServiceInfo(ComponentName(app, service), 0)
            assertTrue(info.enabled && info.exported)
            assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", info.permission)
        }
        val token = requireNotNull(todayToken(app, true))
        try {
            assertEquals(app.packageName, token.creatorPackage)
            assertEquals(token, todayToken(app, false))
        } finally { token.cancel() }
        assertNull(todayToken(app, false))
    }

    @Test fun backupAlarmWithoutPrimary() {
        host("Ожидание резервного напоминания").use {
            val alarms = app.getSystemService(AlarmManager::class.java)
            val manager = app.getSystemService(NotificationManager::class.java)
            fun pending(id: String) = PendingIntent.getBroadcast(app, 0,
                Intent(app, ReminderReceiver::class.java).apply {
                    action = ReminderContract.ACTION_TEST
                    identifier = id
                }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
            fun delivered() = manager.activeNotifications.count { it.tag == "test" && it.id == 1 }
            try {
                runBlocking { app.reminderCoordinator.test(1) }
                assertEquals(0, delivered())
                assertNotNull(pending("0:0:backup"))
                pending("0:0")?.let { alarms.cancel(it) }
                val start = SystemClock.elapsedRealtime()
                while (delivered() == 0 && SystemClock.elapsedRealtime() - start < 155_000) Thread.sleep(500)
                assertEquals(1, delivered())
                assertNull(ReminderStore(app).test.value)
            } finally {
                runBlocking { app.reminderCoordinator.test(0) }
            }
        }
    }
}
