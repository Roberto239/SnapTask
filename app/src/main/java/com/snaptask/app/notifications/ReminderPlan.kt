package com.snaptask.app.notifications

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.PlannedReminder
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.ReminderSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The visible occurrence and the series' current database row may have different dates. */
internal data class ReminderRef(
    val taskId: Long,
    val due: Long,
    val expectedDue: Long = due,
    val slot: Int = 0,
) {
    fun matches(task: TaskEntity): Boolean =
        task.id == taskId && task.active && task.dueAt == expectedDue
}

internal val TaskEntity.active: Boolean
    get() = !isCompleted && deletedAt == null && dueAt != null

internal fun TaskEntity.nextAfterCurrent(now: Long): Long? = dueAt?.let {
    ReminderSchedule.nextOccurrenceSkippingCurrent(
        it, RecurrenceUnit.fromValue(recurrenceUnit), now, recurrenceUntil, yearAnchor,
    )
}

internal data class Rollover(val next: Long, val reminder: PlannedReminder)

/**
 * Keep the checklist editable until Done or the first alert for the next occurrence.
 * A lead longer than the interval cannot be delivered before the current occurrence.
 */
internal fun TaskEntity.rollover(now: Long): Rollover? {
    val due = dueAt ?: return null
    val next = nextAfterCurrent(due) ?: return null
    val alarm = ReminderSchedule.triggersFor(next, ReminderOffsets.parse(reminderOffsets))
        .filter { it.slot == 0 || it.triggerAt > maxOf(due, now) }
        .minBy { it.triggerAt }
    return Rollover(next, alarm)
}

/** A single outstanding snooze OR escalation per task, with no task content. */
internal data class FollowUp(
    val ref: ReminderRef,
    val at: Long,
    val repeatNumber: Int = 0,
    val minutes: Int = 0,
) {
    val snoozed get() = repeatNumber == 0

    fun validFor(task: TaskEntity): Boolean =
        ref.matches(task) && (snoozed || minutes == task.escalationMinutes)

    fun encode(): String = with(ref) {
        "$due,$expectedDue,$slot,$at,$repeatNumber,$minutes"
    }

    companion object {
        const val MAX_REPEATS = 6
        private val intervals = setOf(5, 10, 15)

        fun repeat(ref: ReminderRef, now: Long, minutes: Int, number: Int = 1): FollowUp? {
            if (ref.slot != 0 || minutes !in intervals || number !in 1..MAX_REPEATS) return null
            return FollowUp(ref, now + minutes * 60_000L, number, minutes)
        }

        fun decode(taskId: Long, raw: String?): FollowUp? {
            val parts = raw?.split(',') ?: return null
            if (parts.size != 6) return null
            val due = parts[0].toLongOrNull() ?: return null
            val expected = parts[1].toLongOrNull() ?: return null
            val slot = parts[2].toIntOrNull() ?: return null
            val at = parts[3].toLongOrNull() ?: return null
            val number = parts[4].toIntOrNull() ?: return null
            val minutes = parts[5].toIntOrNull() ?: return null
            if (expected < due || slot !in 0..ReminderOffsets.MAX_EXTRA_REMINDERS) return null
            if (number !in 0..MAX_REPEATS) return null
            if (number == 0 && minutes != 0 || number > 0 && (minutes !in intervals || slot != 0)) return null
            return FollowUp(ReminderRef(taskId, due, expected, slot), at, number, minutes)
        }
    }
}

/** One bit per preset. Older advance alerts must never replace a newer notification. */
internal data class Delivery(val due: Long, val slots: Int = 0) {
    fun delivered(slot: Int): Delivery = copy(slots = slots or (1 shl slot))

    fun skip(slot: Int): Boolean = (slots and 1) != 0 || (slot != 0 && (slots shr slot) != 0)
}

internal data class ReminderOptions(
    val pinned: Boolean = false,
    val morning: Boolean = false,
    val minute: Int = 9 * 60,
) {
    val time: LocalTime get() = LocalTime.ofSecondOfDay(minute.coerceIn(0, 719) * 60L)

    fun nextMorning(now: Long, zone: ZoneId, lastDay: LocalDate?): Long? {
        if (!morning) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun at(day: LocalDate) = day.atTime(time).atZone(zone).toInstant().toEpochMilli()
        val target = at(today)
        return if (target > now && today != lastDay) target else at(today.plusDays(1))
    }

    fun morningDue(at: Long, now: Long, zone: ZoneId, lastDay: LocalDate?): Boolean {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val today = local.toLocalDate()
        return morning && lastDay != today && local.hour < 12 && now >= at &&
            at == today.atTime(time).atZone(zone).toInstant().toEpochMilli()
    }
}

internal data class ReminderTestRun(val at: Long, val index: Int, val count: Int) {
    init {
        require(count == 1 || count == SERIES_SIZE)
        require(index in 1..count)
    }

    fun next(now: Long): ReminderTestRun? =
        if (index == count) null else copy(at = now + INTERVAL_MS, index = index + 1)

    companion object {
        const val SERIES_SIZE = 10
        const val INTERVAL_MS = 60_000L
        const val FIRST_DELAY_MS = 10_000L
    }
}

internal fun nearestTask(tasks: List<TaskEntity>, now: Long): TaskEntity? =
    tasks.asSequence().filter { it.active && it.dueAt!! > now }.minByOrNull { it.dueAt!! }

internal data class TodaySummary(val title: String, val lines: List<String>) {
    val text: String get() = "$title: ${lines.joinToString(". ")}"
}

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

internal fun todaySummary(tasks: List<TaskEntity>, now: Long, zone: ZoneId): TodaySummary? {
    val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val lines = tasks.asSequence()
        .filter { it.active && it.dueAt!! in start until end }
        .sortedBy { it.dueAt }
        .map {
            val time = Instant.ofEpochMilli(it.dueAt!!).atZone(zone).format(clockFormat)
            "$time — ${it.title.trim()}"
        }.toList()
    if (lines.isEmpty()) return null
    val count = lines.size
    val noun = when {
        count % 100 in 11..14 -> "задач"
        count % 10 == 1 -> "задача"
        count % 10 in 2..4 -> "задачи"
        else -> "задач"
    }
    return TodaySummary("Сегодня $count $noun", lines)
}
