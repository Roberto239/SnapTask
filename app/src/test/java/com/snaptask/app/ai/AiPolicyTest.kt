package com.snaptask.app.ai

import com.snaptask.app.vlm.EventExtraction
import com.snaptask.app.vlm.ExtractionContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPolicyTest {
    private val today = LocalDate.of(2026, 12, 21)
    private val allowed = AiOptions(consent = true, providers = setOf(Provider.OPEN_ROUTER))
    private val event = EventExtraction("Семинар", "", today, LocalTime.NOON, rawText = "", durationMs = 0, generatedTokens = 0)

    @Test fun noConsentNoKeyAndOfflineNeverTouchTheNetwork() = runTest {
        val cases = listOf(
            allowed.copy(consent = false),
            allowed.copy(mode = AiMode.OFFLINE),
            allowed.copy(providers = emptySet()),
        )
        cases.forEach { options ->
            val result = routeAnalysis(options, online = { throw AssertionError("network") }, offline = { listOf(event) })
            assertEquals(listOf(event), result.events)
            assertTrue(result.offline)
        }
        val online = routeAnalysis(
            allowed.copy(mode = AiMode.ONLINE, consent = false),
            online = { throw AssertionError("network") }, offline = { throw AssertionError("offline") },
        )
        assertTrue(online.events.isEmpty())
        assertFalse(online.offline)
        assertTrue(online.status.contains("согласия"))
    }

    @Test fun autoFallsBackAndOnlineOnlyReturnsSafeErrorWithoutLocalInference() = runTest {
        for (error in listOf(AiFailure("Нет подключения"), AiFailure(LIMIT_MESSAGE), Exception("sensitive-value"))) {
            val auto = routeAnalysis(allowed, { throw error }, { listOf(event) })
            assertTrue(auto.offline)
            assertEquals(listOf(event), auto.events)
            assertFalse(auto.status.contains("sensitive-value"))
            val online = routeAnalysis(
                allowed.copy(mode = AiMode.ONLINE), { throw error }, { throw AssertionError("offline") },
            )
            assertTrue(online.events.isEmpty())
            assertFalse(online.offline)
            assertTrue(online.status.isNotBlank())
            assertFalse(online.status.contains("sensitive-value"))
        }
    }

    @Test fun successfulOnlineTimetableDoesNotEnableLocalReplacement() = runTest {
        val answer = AnalysisResult(listOf(event), "Провайдер")
        for (mode in listOf(AiMode.AUTO, AiMode.ONLINE)) {
            val result = routeAnalysis(allowed.copy(mode = mode), { answer }, { throw AssertionError("offline") })
            assertFalse(result.offline)
            assertEquals(answer, result)
        }
    }

    @Test fun cancellationDoesNotStartFallback() = runTest {
        try {
            routeAnalysis(allowed, { throw CancellationException() }, { throw AssertionError("offline") })
            throw AssertionError("Cancellation lost")
        } catch (_: CancellationException) {
            // Expected.
        }
    }

    @Test fun quotaIncludesRetriesAndSurvivesClockRollback() {
        var usage = DailyUsage(0, 0)
        repeat(15) { usage = usage.reserve(100) }
        assertThrows(AiFailure::class.java) { usage.reserve(100) }
        assertThrows(AiFailure::class.java) { usage.reserve(99) }
        assertEquals(DailyUsage(101, 1), usage.reserve(101))
    }

    @Test fun retryAfterSupportsDatesAndSeconds() {
        val now = Instant.parse("2026-12-21T00:00:00Z").toEpochMilli()
        assertEquals(120L, retryAfterSeconds("120", now))
        assertEquals(90L, retryAfterSeconds("Mon, 21 Dec 2026 00:01:30 GMT", now))
        assertEquals(60L, retryAfterSeconds("bad", now))
        assertEquals(60L, retryAfterSeconds(null, now))
    }

    @Test fun modelsMustBeExplicitlyFreeAndCompatible() {
        val model = RouterModel(
            "vendor/model:free", setOf("text", "image"), setOf("text"), setOf("response_format"),
            mapOf("prompt" to "0", "completion" to "0.00"),
        )
        assertTrue(model.supports(true))
        assertTrue(model.copy(id = "openrouter/free").supports(true))
        assertFalse(model.copy(id = "vendor/model").supports(true))
        assertFalse(model.copy(pricing = model.pricing + ("image" to "0.00001")).supports(true))
        assertFalse(model.copy(pricing = emptyMap()).supports(false))
        assertFalse(model.copy(parameters = emptySet()).supports(false))
        assertFalse(model.copy(inputs = setOf("text")).supports(true))
        assertTrue(model.copy(inputs = setOf("text")).supports(false))
        listOf("https://example.test:free", "vendor/model", "vendor/x:free:paid", "openrouter/auto")
            .forEach { id -> assertThrows(IllegalArgumentException::class.java) { AiConfig(models = listOf(id)) } }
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

    @Test fun cacheSeparatesContextsAndPrivacyAndPromptVersion() {
        val context = ExtractionContext(listOf("Учёба"), today)
        fun hash(
            options: AiOptions = allowed,
            config: AiConfig = AiConfig(),
            ctx: ExtractionContext = context,
        ) = cacheKey(null, options, config, "текст", ctx)
        assertNotEquals(hash(), hash(allowed.copy(textOnly = true)))
        assertNotEquals(hash(), hash(allowed.copy(generation = 1)))
        assertNotEquals(hash(), hash(config = AiConfig(promptVersion = 2)))
        assertNotEquals(hash(), hash(ctx = context.copy(today = today.plusDays(1))))
        assertNotEquals(hash(), hash(ctx = context.copy(categories = listOf("Дом"))))
    }

    @Test fun orderingDuplicatesAndLimit() {
        val events = (1..15).reversed().map { event.copy(date = today.plusDays(it.toLong())) }
        val result = sortedEvents(events + event + event.copy(title = " СЕМИНАР  "))
        assertEquals(10, result.size)
        assertEquals(event, result.first())
        assertEquals(today.plusDays(9), result.last().date)
    }
}
