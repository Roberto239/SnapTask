package com.snaptask.app

import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/** XOS freezes background inference. Only the empty debug test host can be shown over the lock screen. */
internal fun ComponentActivity.keepTestVisible() {
    check(packageName == "com.snaptask.app.testbed" && javaClass == ComponentActivity::class.java)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setShowWhenLocked(true)
    setTurnScreenOn(true)
}

internal fun benchmarkActivity(): ActivityScenario<ComponentActivity> {
    check(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.snaptask.app.testbed")
    return ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
        activity.keepTestVisible()
        activity.setContentView(TextView(activity).apply {
            text = "SnapTask QA\nИдёт проверка распознавания"
            gravity = android.view.Gravity.CENTER
            textSize = 20f
        })
    }
}

internal fun inferenceWindow() = TestRule { test, _ ->
    object : Statement() {
        override fun evaluate() {
            benchmarkActivity().use { test.evaluate() }
        }
    }
}
