package com.snaptask.app.ui.screens.taskeditor

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.ocr.OcrLine
import com.snaptask.app.ocr.OcrResult
import com.snaptask.app.vlm.EventExtraction
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class PhotoEditingTest {
    private val event = EventExtraction("Семинар", "", LocalDate.of(2027, 1, 21), LocalTime.NOON,
        rawText = "", durationMs = 0, generatedTokens = 0)

    @Test fun weakDigitsAreFlaggedEvenWithHighAverageConfidence() {
        fun reading(text: String) = PhotoReading.from(
            OcrResult(text, listOf(OcrLine(text, .71f)), .96f, 10)
        )
        assertTrue(reading("Начало 12:30").uncertainNumbers)
        assertFalse(reading("Семинар").uncertainNumbers)
    }

    @Test fun ambiguousDatesAndRepairedDigitsNeedReview() {
        fun check(text: String) = PhotoReading.from(
            OcrResult(text, listOf(OcrLine(text, .99f)), .99f, 20)
        ).uncertainNumbers
        assertTrue(check("101.07.2021"))
        assertTrue(check("Кабинет 3О4"))
        assertFalse(check("Кабинет 304"))
    }

    @Test fun correctionOnlyChangesOcrAndInvalidatesItsOldConfidence() {
        val before = TaskEditorUiState(photoPath = "photo.jpg", recognizedText = "Семинар 12:30",
            notes = "Уточнить адрес", photoTextDraft = "Семинар 12:50", photoReading = PhotoReading(92, true))
        val fixed = before.withPhotoText(before.photoTextDraft!!)
        assertEquals("Семинар 12:50", fixed.recognizedText)
        assertNull(fixed.photoReading)
        assertNull(fixed.photoTextDraft)
        assertEquals(before.notes, fixed.notes)
        assertEquals(before.photoReading, before.withPhotoText(before.recognizedText).photoReading)
        assertThrows(IllegalArgumentException::class.java) { before.withPhotoText("   ") }
        assertThrows(IllegalArgumentException::class.java) { before.withPhotoText("x".repeat(PHOTO_TEXT_LIMIT + 1)) }
    }

    @Test fun batchSelectionExcludesExistingTasksAndPreservesEdits() {
        val edited = ReviewItem(event.copy(description = "Аудитория 1"))
        val duplicate = ReviewItem(event, duplicate = TaskEntity(title = event.title), merge = true)
        val state = TaskEditorUiState(review = listOf(edited, duplicate))
        val none = state.selectNewReminders(false)
        assertTrue(none.selected.isEmpty())
        assertFalse(none.canSaveSelection)
        val fresh = none.selectNewReminders(true)
        assertEquals(listOf(edited), fresh.selected)
        assertFalse(fresh.review.last().merge)
        assertTrue(fresh.canSaveSelection)
        assertFalse(state.copy(review = listOf(edited, edited)).selectNewReminders(true).canSaveSelection)
    }
}
