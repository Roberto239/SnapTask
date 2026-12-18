package com.snaptask.app.benchmark

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        val context = InstrumentationRegistry.getInstrumentation().context
        context.startForegroundService(
            Intent(context, BaselineKeepAliveService::class.java),
        )
        try {
            rule.collect(packageName = PACKAGE_NAME, includeInStartupProfile = true) {
                device.executeShellCommand(
                    "pm grant $PACKAGE_NAME android.permission.POST_NOTIFICATIONS",
                )
                pressHome()
                startActivityAndWait()
                device.wait(Until.hasObject(By.text("SnapTask")), 10_000)

                device.findObject(By.text("Календарь"))?.click()
                device.waitForIdle()

                device.findObject(By.text("Задачи"))?.click()
                device.waitForIdle()

                device.findObject(By.text("Настройки"))?.click()
                device.waitForIdle()
            }
        } finally {
            context.stopService(Intent(context, BaselineKeepAliveService::class.java))
        }
    }

    private companion object {
        const val PACKAGE_NAME = "com.snaptask.app"
    }
}
