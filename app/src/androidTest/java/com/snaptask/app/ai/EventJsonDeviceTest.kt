package com.snaptask.app.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.snaptask.app.vlm.ExtractionContext
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EventJsonDeviceTest {
    @Test
    fun checksPastedAndOnlineEventsAgainstOcr() {
        val extraction = ExtractionContext(today = LocalDate.of(2026, 12, 15))
        val source = "Консультация по физике 19.12.2026 15:30–16:10"
        val document = """{"events":[{"title":"Консультация по физике","date":"2026-12-19","time":"15:30","endTime":"16:10"}]}"""
        val event = EventJson.parse(document, source, extraction).single()
        assertEquals(LocalDate.of(2026, 12, 19), event.date)
        assertEquals(LocalTime.of(15, 30), event.time)
        assertEquals(LocalTime.of(16, 10), event.endTime)
        for (invalid in listOf(
            document.replace("16:10", "18:10"),
            document.replace("2026-12-19", "2026-12-21"),
            document.replaceFirst("{", """{"events":[],"""),
            document.replaceFirst("{", """{"extra":1,"""),
            "$document trailing",
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                EventJson.parse(invalid, source, extraction)
            }
            assertEquals(REVIEW_MESSAGE, error.message)
        }
    }
}
