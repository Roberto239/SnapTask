package com.snaptask.app.ui.screens.taskeditor

import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.MainActivity
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Exercise the real editor, Hilt dependencies, OCR and decoder without saving a task. */
class PhotoWorkflowDeviceTest {
    @Test fun correctionsDriveReviewAndChecklistUntilThePhotoIsRemoved() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(instrumentation.targetContext.packageName == "com.snaptask.app.testbed")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var editor: TaskEditorViewModel
            scenario.onActivity { activity ->
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                editor = ViewModelProvider(activity)[TaskEditorViewModel::class.java]
            }
            fun idle(): TaskEditorUiState = runBlocking {
                withTimeout(60_000) { editor.state.first { !it.busy } }.also { assertNull(it.errorMessage) }
            }
            assertTrue(idle().isNew)
            val photo = editor.newPhotoFile()
            try {
                instrumentation.context.assets.open("real_photos/russian_notice_tree_planting_holiday.jpg").use { input ->
                    photo.outputStream().use { input.copyTo(it) }
                }
                scenario.onActivity {
                    editor.onPhotoCaptured(photo)
                    editor.editPhotoText()
                }
                val scanned = idle()
                assertNotNull(scanned.photoReading)
                assertFalse(scanned.photoTextDraft.isNullOrBlank())
                scenario.onActivity {
                    editor.changePhotoText("Отменённая правка")
                    editor.changePhotoText(null)
                    editor.editPhotoText()
                }
                assertEquals(scanned.recognizedText, idle().photoTextDraft)
                val corrected = "Собеседования 29.12.2027\n10:00–10:30\n11:00–11:30\n☐ Паспорт\n☐ Анкета"
                scenario.onActivity {
                    editor.changePhotoText(corrected)
                    editor.applyPhotoText()
                }
                val preview = idle()
                assertEquals(corrected, preview.recognizedText)
                assertNull(preview.photoReading)
                assertEquals(listOf(LocalTime.of(10, 0), LocalTime.of(11, 0)), preview.review.map { it.event.time })
                assertTrue(preview.review.all { it.event.date == LocalDate.of(2027, 12, 29) })
                scenario.onActivity {
                    editor.selectNewReminders(false)
                    assertFalse(editor.state.value.canSaveSelection)
                    editor.selectNewReminders(true)
                    assertEquals(2, editor.state.value.selected.size)
                    editor.dismissReview()
                    editor.checklistFromPhoto()
                }
                assertEquals(listOf("Паспорт", "Анкета"), idle().checklist.map { it.text })
                scenario.onActivity {
                    editor.undoFill()
                    assertTrue(editor.state.value.checklist.isEmpty())
                    editor.removePhoto()
                }
                assertEquals("", idle().recognizedText)
                assertNull(idle().photoPath)
                assertFalse(photo.exists())
            } finally {
                photo.delete()
            }
        }
    }
}
