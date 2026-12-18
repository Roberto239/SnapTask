package com.snaptask.app.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Дополнительные напоминания к сроку задачи (минуты до срока). */
data class ReminderOffsetOption(val minutes: Int, val label: String)

data class PlannedReminder(
    val slot: Int,
    val offsetMinutes: Int,
    val triggerAt: Long,
)

object ReminderOffsets {
    val PRESETS: List<ReminderOffsetOption> = listOf(
        ReminderOffsetOption(1440, "За 1 день"),
        ReminderOffsetOption(60, "За 1 час"),
        ReminderOffsetOption(15, "За 15 минут"),
    )

    const val MAX_EXTRA_REMINDERS = 3
    const val MAX_OFFSET_MINUTES = 60 * 24 * 30

    fun parse(raw: String): Set<Int> = raw
        .split(',')
        .mapNotNull { it.trim().toIntOrNull() }
        .filter { it in 1..MAX_OFFSET_MINUTES }
        .toSet()

    fun format(offsets: Set<Int>): String = offsets
        .filter { it in 1..MAX_OFFSET_MINUTES }
        .sortedDescending()
        .joinToString(",")

    /** Смещения, для которых реально планируются отдельные будильники. */
    fun scheduled(offsets: Set<Int>): List<Int> = offsets
        .filter { it in 1..MAX_OFFSET_MINUTES }
        .sortedDescending()
        .take(MAX_EXTRA_REMINDERS)

    fun triggerAt(dueAt: Long, offsetMinutes: Int): Long =
        dueAt - offsetMinutes * 60_000L

    fun label(minutes: Int): String = PRESETS.firstOrNull { it.minutes == minutes }?.label ?: when {
        minutes % 1440 == 0 -> "За ${minutes / 1440} дн."
        minutes % 60 == 0 -> "За ${minutes / 60} ч."
        else -> "За $minutes мин."
    }

    fun labelLower(minutes: Int): String = label(minutes).replaceFirstChar { it.lowercase() }

    fun lead(minutes: Int): String = when {
        minutes % 1440 == 0 -> "Через ${minutes / 1440} дн."
        minutes % 60 == 0 -> "Через ${minutes / 60} ч."
        else -> "Через $minutes мин."
    }
}

/** Варианты гибкой отсрочки из уведомления. */
enum class SnoozePreset(val label: String) {
    TEN_MINUTES("10 минут"),
    ONE_HOUR("+1 час"),
    EVENING("Вечером"),
    TOMORROW_MORNING("Завтра в 9:00"),
}

/**
 * Чистая логика расчёта напоминаний. Не зависит от Android и покрыта тестами.
 */
object ReminderSchedule {

    const val MIN_TRIGGER_DELAY_MS = 5_000L
    const val FUTURE_THRESHOLD_MS = 1_000L
    private const val MAX_ITERATIONS = 10_000
    private val EVENING = LocalTime.of(19, 0)
    private val MORNING = LocalTime.of(9, 0)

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

    /**
     * Следующее срабатывание, начиная со следующего после [dueAt] (текущее
     * повторение пропускается). Нужно, когда повторяющуюся задачу выполнили
     * досрочно по дополнительному напоминанию.
     */
    fun nextOccurrenceSkippingCurrent(
        dueAt: Long,
        recurrence: RecurrenceUnit,
        now: Long = System.currentTimeMillis(),
    ): Long? {
        if (recurrence == RecurrenceUnit.NONE) return null
        val following = nextOccurrenceAfter(dueAt, recurrence)
        return nextOccurrence(following, recurrence, now)
    }

    fun nextOccurrenceAfter(epochMillis: Long, recurrence: RecurrenceUnit): Long {
        val zoned = Instant.ofEpochMilli(epochMillis).atZone(DateUtils.zone)
        val advanced = when (recurrence) {
            RecurrenceUnit.NONE -> zoned
            RecurrenceUnit.DAILY -> zoned.plusDays(1)
            RecurrenceUnit.WEEKLY -> zoned.plusWeeks(1)
            RecurrenceUnit.MONTHLY -> zoned.plusMonths(1)
            RecurrenceUnit.WEEKDAYS -> nextWeekday(zoned)
            RecurrenceUnit.BIWEEKLY -> zoned.plusWeeks(2)
            RecurrenceUnit.YEARLY -> zoned.plusYears(1)
        }
        return advanced.toInstant().toEpochMilli()
    }

    private fun nextWeekday(start: ZonedDateTime): ZonedDateTime {
        var candidate = start.plusDays(1)
        while (candidate.dayOfWeek == DayOfWeek.SATURDAY || candidate.dayOfWeek == DayOfWeek.SUNDAY) {
            candidate = candidate.plusDays(1)
        }
        return candidate
    }

    /** Ближайший будний день, не раньше [date] (для якоря «по будням»). */
    fun firstWeekdayOnOrAfter(date: LocalDate): LocalDate {
        var candidate = date
        while (candidate.dayOfWeek == DayOfWeek.SATURDAY || candidate.dayOfWeek == DayOfWeek.SUNDAY) {
            candidate = candidate.plusDays(1)
        }
        return candidate
    }

    /**
     * Все будильники задачи: основной (slot = 0, offset = 0) и дополнительные
     * напоминания. Порядок слотов фиксирован: чем больше «запас», тем раньше
     * срабатывание.
     */
    fun triggersFor(dueAt: Long, offsets: Set<Int>): List<PlannedReminder> = buildList {
        add(PlannedReminder(slot = 0, offsetMinutes = 0, triggerAt = dueAt))
        ReminderOffsets.scheduled(offsets).forEachIndexed { index, minutes ->
            add(
                PlannedReminder(
                    slot = index + 1,
                    offsetMinutes = minutes,
                    triggerAt = ReminderOffsets.triggerAt(dueAt, minutes),
                ),
            )
        }
    }

    /** Момент срабатывания для выбранного варианта отсрочки. */
    fun snoozeTarget(preset: SnoozePreset, now: Long = System.currentTimeMillis()): Long {
        val zone = DateUtils.zone
        return when (preset) {
            SnoozePreset.TEN_MINUTES -> now + 10 * 60_000L
            SnoozePreset.ONE_HOUR -> now + 60 * 60_000L
            SnoozePreset.EVENING -> {
                val zoned = Instant.ofEpochMilli(now).atZone(zone)
                val todayEvening = zoned.toLocalDate().atTime(EVENING).atZone(zone)
                val target = if (todayEvening.toInstant().isAfter(zoned.toInstant())) {
                    todayEvening
                } else {
                    zoned.toLocalDate().plusDays(1).atTime(EVENING).atZone(zone)
                }
                target.toInstant().toEpochMilli()
            }
            SnoozePreset.TOMORROW_MORNING -> {
                val zoned = Instant.ofEpochMilli(now).atZone(zone)
                zoned.toLocalDate().plusDays(1).atTime(MORNING).atZone(zone).toInstant().toEpochMilli()
            }
        }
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
