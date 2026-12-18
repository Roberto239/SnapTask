package com.snaptask.app.domain

import java.time.Instant

/**
 * Чистая логика расчёта напоминаний. Не зависит от Android и покрыта тестами.
 */
object ReminderSchedule {

    const val MIN_TRIGGER_DELAY_MS = 5_000L
    const val FUTURE_THRESHOLD_MS = 1_000L
    private const val MAX_ITERATIONS = 10_000

    /**
     * Следующее срабатывание после [dueAt], строго позже [now].
     * Для задачи без повторения возвращает null.
     */
    fun nextOccurrence(
        dueAt: Long,
        recurrence: RecurrenceUnit,
        now: Long = System.currentTimeMillis(),
    ): Long? {
        if (recurrence == RecurrenceUnit.NONE) return null

        var next = dueAt
        var iterations = 0
        while (next <= now && iterations < MAX_ITERATIONS) {
            next = nextOccurrenceAfter(next, recurrence)
            iterations++
        }
        return if (next > now) next else null
    }

    fun nextOccurrenceAfter(epochMillis: Long, recurrence: RecurrenceUnit): Long {
        val zoned = Instant.ofEpochMilli(epochMillis).atZone(DateUtils.zone)
        val advanced = when (recurrence) {
            RecurrenceUnit.NONE -> zoned
            RecurrenceUnit.DAILY -> zoned.plusDays(1)
            RecurrenceUnit.WEEKLY -> zoned.plusWeeks(1)
            RecurrenceUnit.MONTHLY -> zoned.plusMonths(1)
        }
        return advanced.toInstant().toEpochMilli()
    }

    /** Будущее время срока либо ближайший допустимый момент для просроченного. */
    fun triggerAt(dueAt: Long, now: Long): Long =
        if (dueAt > now + FUTURE_THRESHOLD_MS) dueAt else now + MIN_TRIGGER_DELAY_MS

    fun shouldSchedule(
        dueAt: Long?,
        isCompleted: Boolean,
        isDeleted: Boolean,
        now: Long,
    ): Boolean = dueAt != null &&
        !isCompleted &&
        !isDeleted &&
        dueAt > now + FUTURE_THRESHOLD_MS
}
