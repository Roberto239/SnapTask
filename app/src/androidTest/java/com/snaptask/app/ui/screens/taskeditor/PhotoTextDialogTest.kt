package com.snaptask.app.ui.screens.taskeditor

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.keepTestVisible
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class PhotoTextDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun editCancelAndAnalyzeAtLargeFont() {
        assumeTrue(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.snaptask.app.testbed")
        compose.activityRule.scenario.onActivity { it.keepTestVisible() }
        val draft = mutableStateOf<String?>("Лекция 12:30")
        var analyzed: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MaterialTheme {
                    draft.value?.let { text ->
                        PhotoTextDialog(text, PhotoReading(89, true), { draft.value = it }) { analyzed = text }
                    }
                }
            }
        }
        compose.onNodeWithText("Отмена").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(null, draft.value)
            assertEquals(null, analyzed)
            draft.value = "Лекция 12:30"
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("   ")
        compose.onNodeWithText("Разобрать текст").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Лекция 12:50")
        compose.onNodeWithText("Разобрать текст").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("Лекция 12:50", analyzed) }
    }
}
