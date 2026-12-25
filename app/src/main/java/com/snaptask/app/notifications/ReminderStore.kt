package com.snaptask.app.notifications

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Deliberately closed vocabulary. Never pass exceptions, identifiers or task data to the log. */
internal enum class ReminderEvent {
    RESTORE, BOOT, CLOCK_CHANGE, EXACT, INEXACT, BACKUP_FAILED, SCHEDULE_FAILED, CANCEL_FAILED,
    DUE, SNOOZE, REPEAT, DONE, CHECKLIST, TEST, MORNING, POSTED, BLOCKED, FAILED,
}

internal data class ReminderStatus(
    val notifications: Boolean,
    val channel: Boolean,
    val exact: Boolean,
    val unrestricted: Boolean,
    val backgroundRestricted: Boolean,
) {
    val canPost get() = notifications && channel

    fun report(sdk: Int, events: List<ReminderEvent>): String = buildString {
        appendLine("SnapTask / reminders")
        appendLine("Android API: $sdk")
        appendLine("notifications=$notifications channel=$channel exact=$exact")
        appendLine("batteryExempt=$unrestricted backgroundRestricted=$backgroundRestricted")
        events.takeLast(MAX_EVENTS).forEach { appendLine(it.name) }
    }
}

private const val MAX_EVENTS = 64

/** Small, process-local scheduling journal. The database remains the source of all content. */
@Singleton
class ReminderStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("reminders_v2", Context.MODE_PRIVATE)
    private val mutableOptions = MutableStateFlow(
        ReminderOptions(
            pinned = prefs.getBoolean("pin", false),
            morning = prefs.getBoolean("morning", false),
            minute = prefs.getInt("minute", 540).takeIf { it in 0..719 } ?: 540,
        ),
    )
    internal val options = mutableOptions.asStateFlow()
    private val mutableTest = MutableStateFlow(
        prefs.getLong("test_at", 0).takeIf { it > 0 }?.let {
            runCatching { ReminderTestRun(it, prefs.getInt("test_i", 1), prefs.getInt("test_n", 1)) }
                .getOrNull()
        },
    )
    internal val test = mutableTest.asStateFlow()
    private val mutableEvents = MutableStateFlow(
        prefs.getString("events", null).orEmpty().split(',')
            .mapNotNull { name -> ReminderEvent.entries.find { it.name == name } }
            .takeLast(MAX_EVENTS),
    )
    internal val events = mutableEvents.asStateFlow()

    @Synchronized
    internal fun record(event: ReminderEvent) {
        val entries = (events.value + event).takeLast(MAX_EVENTS)
        prefs.edit { putString("events", entries.joinToString(",") { it.name }) }
        mutableEvents.value = entries
    }

    internal fun setOptions(value: ReminderOptions) {
        prefs.edit {
            putBoolean("pin", value.pinned)
            putBoolean("morning", value.morning)
            putInt("minute", value.minute)
        }
        mutableOptions.value = value
    }

    internal var lastMorning: LocalDate?
        get() = prefs.getString("last_day", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        set(day) = prefs.edit { putString("last_day", day?.toString()) }

    internal var morningAt: Long
        get() = prefs.getLong("morning_at", 0L)
        set(value) = prefs.edit { putLong("morning_at", value) }

    internal fun setTest(run: ReminderTestRun?) {
        prefs.edit {
            putLong("test_at", run?.at ?: 0L)
            putInt("test_i", run?.index ?: 1)
            putInt("test_n", run?.count ?: 1)
        }
        mutableTest.value = run
    }

    internal fun delivery(id: Long, due: Long): Delivery {
        val slots = if (prefs.getLong("due:$id", 0) == due) prefs.getInt("slots:$id", 0) else 0
        return Delivery(due, slots)
    }

    internal fun delivered(ref: ReminderRef) {
        val delivery = delivery(ref.taskId, ref.due).delivered(ref.slot)
        prefs.edit {
            putLong("due:${ref.taskId}", delivery.due)
            putInt("slots:${ref.taskId}", delivery.slots)
        }
    }

    internal fun followUp(id: Long) = FollowUp.decode(id, prefs.getString("follow:$id", null))

    internal fun setFollowUp(id: Long, value: FollowUp?) {
        prefs.edit { putString("follow:$id", value?.encode()) }
    }

    internal fun forget(id: Long) {
        prefs.edit {
            remove("due:$id")
            remove("slots:$id")
            remove("follow:$id")
        }
    }

    internal fun knownIds(): Set<Long> = prefs.all.keys.mapNotNullTo(mutableSetOf()) {
        it.substringAfter(':', "").toLongOrNull()
    }
}
