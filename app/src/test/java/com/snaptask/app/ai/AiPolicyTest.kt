package com.snaptask.app.ai

import com.snaptask.app.vlm.EventExtraction
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Проверка совместимости схемы подписанного каталога и правил разбора дат. */
class AiPolicyTest {
    private val today = LocalDate.of(2026, 12, 21)
    private val event = EventExtraction("Семинар", "", today, LocalTime.NOON, rawText = "", durationMs = 0, generatedTokens = 0)

    @Test fun catalogKeepsOnlyExplicitlyFreeModels() {
        listOf("google/gemma-4-31b-it:free", "openrouter/free").forEach { id ->
            assertTrue(isFreeModel(id))
            AiConfig(models = listOf(id))
        }
        listOf("https://example.test:free", "vendor/model", "vendor/x:free:paid", "openrouter/auto")
            .forEach { id ->
                assertFalse(isFreeModel(id))
                assertThrows(IllegalArgumentException::class.java) { AiConfig(models = listOf(id)) }
            }
    }

    @Test fun groundedDatesIncludeYearAndRelativeAnchorAndTimeRange() {
        val evidence = TemporalEvidence("Семинар 24.12.2026 09:00–10:30\nЗавтра отчёт", today)
        val start = LocalTime.of(9, 0)
        val end = LocalTime.of(10, 30)
        assertTrue(evidence.permits(today.plusDays(3), start, end))
        assertTrue(evidence.permits(today.plusDays(1), null, null))
        assertFalse(evidence.permits(today, start, end))
        assertFalse(evidence.permits(today.plusDays(3).plusYears(1), start, end))
        assertFalse(evidence.permits(today.plusDays(3), end, start))
        assertFalse(evidence.permits(null, null, end))
        assertFalse(evidence.permits(null, LocalTime.NOON, null))
        assertFalse(evidence.permitsText("Отчёт 23.12.2026 в 22:30"))
        assertFalse(TemporalEvidence("Конференция 12.10.2026", today).permits(null, LocalTime.of(12, 10), null))
    }

    @Test fun orderingDuplicatesAndLimit() {
        val events = (1..15).reversed().map { event.copy(date = today.plusDays(it.toLong())) }
        val result = sortedEvents(events + event + event.copy(title = " СЕМИНАР  "))
        assertEquals(10, result.size)
        assertEquals(event, result.first())
        assertEquals(today.plusDays(9), result.last().date)
    }
}
