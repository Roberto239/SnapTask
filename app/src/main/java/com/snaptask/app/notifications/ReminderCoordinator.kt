package com.snaptask.app.notifications

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.TaskDao
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.DateUtils
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.ReminderSchedule
import com.snaptask.app.domain.SnoozePreset
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One serialized delivery path for boot, rescheduling, exact/inexact twins and user actions.
 * The repository depends only on AlarmScheduler and ReminderNotifications, never this class.
 */
@Singleton
class ReminderCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val tasks: TasksRepository,
    private val dao: TaskDao,
    private val alarms: AlarmScheduler,
    private val notifications: ReminderNotifications,
    private val store: ReminderStore,
) {
    private val started = AtomicBoolean()
    private val mutex = Mutex()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) { restore() }
        scope.launch(Dispatchers.IO) {
            guarded {
                store.options.map { it.pinned }.distinctUntilChanged().collectLatest { enabled ->
                    if (enabled) {
                        tasks.observeTasks().map { rows ->
                            nearestTask(rows.map { it.task }, System.currentTimeMillis())
                        }.distinctUntilChanged().collect { notifications.pin(it) }
                    } else {
                        notifications.pin(null)
                    }
                }
            }
        }
    }

    internal fun status(): ReminderStatus = ReminderStatus(
        notifications = notifications.enabled(),
        channel = notifications.channelEnabled(),
        exact = alarms.canScheduleExactAlarms(),
        unrestricted = runCatching {
            context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false),
        backgroundRestricted = runCatching {
            context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        }.getOrDefault(false),
    )

    internal suspend fun restore(event: ReminderEvent = ReminderEvent.RESTORE) = serialized {
        store.record(event)
        val now = System.currentTimeMillis()
        val active = dao.getAllTasks().filter { it.active }
        val ids = active.mapTo(mutableSetOf()) { it.id }
        for (id in store.knownIds() - ids) {
            alarms.cancelAll(id)
            notifications.cancel(id)
        }
        val canPost = notifications.enabled() && notifications.channelEnabled()
        for (task in active) {
            val id = task.id
            val due = task.dueAt ?: continue
            val delivery = store.delivery(id, due)
            val follow = store.followUp(id)?.forTask(task)
            if (follow != null) {
                if (follow.validFor(task)) alarms.scheduleFollowUp(follow) else alarms.cancelSnooze(id)
            }
            if (delivery.skip(0)) {
                task.rollover(now)?.let { alarms.scheduleRollover(id, due, it) }
                continue
            }
            // Replace future PendingIntents in place. A cold start caused by an alarm must
            // never cancel a different, already-due alarm waiting for its broadcast.
            for (alarm in ReminderSchedule.triggersFor(due, ReminderOffsets.parse(task.reminderOffsets))) {
                if (delivery.skip(alarm.slot)) continue
                if (alarm.triggerAt > now) {
                    alarms.scheduleReminder(id, alarm.triggerAt, alarm.slot, alarm.offsetMinutes)
                } else if (alarm.slot == 0 && (canPost || task.nextAfterCurrent(now) != null) &&
                    !(follow?.snoozed == true && follow.ref.due == due && follow.validFor(task))
                ) {
                    alarms.scheduleReminder(id, now + ReminderSchedule.MIN_TRIGGER_DELAY_MS)
                }
            }
        }
        if (store.options.value.pinned) notifications.pin(nearestTask(active, now))
        armMorning(now)
        store.test.value?.let { alarms.scheduleGlobal(ReminderContract.ACTION_TEST, it.at) }
    }

    internal suspend fun receive(intent: Intent) = serialized {
        val at = intent.getLongExtra(ReminderContract.EXTRA_TRIGGER, 0)
        val now = System.currentTimeMillis()
        if (at > now) return@serialized
        val ref = intent.reminderRef()
        when (intent.action) {
            ReminderContract.ACTION_TEST -> testAlarm(at, now)
            ReminderContract.ACTION_MORNING -> morningAlarm(at, now)
            ReminderContract.ACTION_REMINDER -> if (ref != null) {
                val offset = intent.getIntExtra(ReminderContract.EXTRA_REMINDER_OFFSET, 0)
                regularAlarm(ref, offset, at, now)
            }
            ReminderContract.ACTION_SNOOZE_FIRE -> if (ref != null) followUpAlarm(ref, at, now)
            ReminderContract.ACTION_COMPLETE -> if (ref != null) completeLocked(ref, now)
            ReminderContract.ACTION_SNOOZE -> if (ref != null) {
                val name = intent.getStringExtra(ReminderContract.EXTRA_SNOOZE_PRESET)
                snoozeLocked(ref, SnoozePreset.entries.find { it.name == name } ?: SnoozePreset.FIFTEEN_MINUTES, now)
            }
        }
    }

    private suspend fun regularAlarm(ref: ReminderRef, offset: Int, at: Long, now: Long) {
        val id = ref.taskId
        var task = tasks.getTask(id)?.task?.takeIf { it.active } ?: return
        val rollover = ref.expectedDue != ref.due
        if (rollover) {
            if (task.dueAt != ref.due || !store.delivery(id, ref.due).skip(0) ||
                task.nextAfterCurrent(ref.due) != ref.expectedDue
            ) return
            tasks.advanceRecurring(id, ref.expectedDue)
            task = tasks.getTask(id)?.task?.takeIf { ref.matches(it) } ?: return
        }
        val due = task.dueAt ?: return
        // Collapse delayed lead alerts into one due alert; never let an old offset replace it.
        val slot = if (due <= now) 0 else ref.slot
        val trigger = ReminderSchedule.triggersFor(due, ReminderOffsets.parse(task.reminderOffsets))
            .find { it.slot == slot } ?: return
        if (trigger.triggerAt > now || store.delivery(id, due).skip(slot)) return
        if (slot != 0 && (trigger.offsetMinutes != offset || (at != 0L && at != trigger.triggerAt))) return
        if (slot == 0 && at != 0L && at < due && ref.slot == 0) return
        val pending = store.followUp(id)
        if (pending?.snoozed == true && pending.ref.due == due && pending.validFor(task)) return
        alarms.cancelReminder(id, slot)
        store.record(ReminderEvent.DUE)
        deliver(task, slot, trigger.offsetMinutes, now)
    }

    private suspend fun deliver(task: TaskEntity, slot: Int, offset: Int, now: Long, snoozed: Boolean = false) {
        val due = task.dueAt ?: return
        val next = if (slot == 0) task.nextAfterCurrent(now) else null
        // advanceRecurring resets checklist rows. Preserve this occurrence's state for the
        // interactive notification until Done or the next occurrence's earliest alarm.
        val hold = next != null && next == task.nextAfterCurrent(due) &&
            tasks.observeChecklist(task.id).first().isNotEmpty()
        val ref = ReminderRef(task.id, due, if (hold) due else next ?: due, slot)
        val posted = notifications.post(task, ref, offset, if (snoozed) "Отложенное напоминание" else null)
        val fresh = tasks.getTask(task.id)?.task
        if (fresh == null || !fresh.active || fresh.dueAt != due) {
            notifications.cancel(task.id)
            return
        }
        if (posted) store.delivered(ref)
        if (next != null) {
            if (hold && posted) {
                task.rollover(now)?.let { alarms.scheduleRollover(task.id, due, it) }
            } else {
                tasks.advanceRecurring(task.id, next)
            }
        }
        if (posted && !snoozed) {
            FollowUp.repeat(ref, now, task.escalationMinutes)?.let { alarms.scheduleFollowUp(it) }
        }
        if (slot == 0 && store.options.value.pinned) notifications.pin(nearestTask(dao.getAllTasks(), now))
    }

    private fun FollowUp.forTask(task: TaskEntity): FollowUp =
        if (ref.due == 0L && task.dueAt != null) copy(ref = ref.copy(due = task.dueAt, expectedDue = task.dueAt))
        else this

    private suspend fun followUpAlarm(ref: ReminderRef, at: Long, now: Long) {
        val task = tasks.getTask(ref.taskId)?.task?.takeIf { it.active } ?: return
        val follow = store.followUp(task.id)?.forTask(task) ?: run {
            // Pre-upgrade snooze alarms did not contain a trigger or a journal record.
            if (at == 0L) notifications.post(task, ref.copy(due = task.dueAt!!, expectedDue = task.dueAt))
            return
        }
        if (at != follow.at || follow.at > now) return
        alarms.cancelSnooze(task.id)
        if (!follow.validFor(task)) return
        if (follow.snoozed) {
            store.record(ReminderEvent.SNOOZE)
            if (follow.ref.due == task.dueAt && follow.ref.due <= now && !store.delivery(task.id, follow.ref.due).skip(0)) {
                // A snooze on an early alert can span the deadline.
                deliver(task, 0, 0, now, snoozed = true)
            } else {
                notifications.post(task, follow.ref, header = "Отложенное напоминание")
            }
        } else {
            store.record(ReminderEvent.REPEAT)
            val header = "Повтор ${follow.repeatNumber} из ${FollowUp.MAX_REPEATS}"
            if (notifications.post(task, follow.ref, header = header)) {
                FollowUp.repeat(follow.ref, now, follow.minutes, follow.repeatNumber + 1)
                    ?.let { alarms.scheduleFollowUp(it) }
            }
        }
    }

    internal suspend fun complete(ref: ReminderRef) = serialized { completeLocked(ref, System.currentTimeMillis()) }

    private suspend fun completeLocked(ref: ReminderRef, now: Long) {
        val task = tasks.getTask(ref.taskId)?.task?.takeIf { it.active } ?: return
        if (ref.due != 0L && !ref.matches(task)) return
        val alreadyAdvanced = ref.due != ref.expectedDue ||
            (ref.due == 0L && ref.slot == 0 && task.dueAt!! > now && task.recurrenceUnit != 0)
        if (alreadyAdvanced) {
            alarms.cancelSnooze(task.id)
        } else {
            val next = task.nextAfterCurrent(now)
            if (next != null) tasks.advanceRecurring(task.id, next) else tasks.setCompleted(task.id, true)
        }
        notifications.cancel(task.id)
        store.record(ReminderEvent.DONE)
    }

    internal suspend fun snooze(ref: ReminderRef, preset: SnoozePreset): Boolean {
        var scheduled = false
        serialized { scheduled = snoozeLocked(ref, preset, System.currentTimeMillis()) }
        return scheduled
    }

    private suspend fun snoozeLocked(ref: ReminderRef, preset: SnoozePreset, now: Long): Boolean {
        val task = tasks.getTask(ref.taskId)?.task?.takeIf { it.active } ?: return false
        val follow = FollowUp(ref, ReminderSchedule.snoozeTarget(preset, now)).forTask(task)
        if (!follow.validFor(task)) return false
        alarms.cancelSnooze(task.id)
        if (!alarms.scheduleFollowUp(follow)) return false
        notifications.cancel(task.id)
        store.record(ReminderEvent.SNOOZE)
        return true
    }

    internal suspend fun check(ref: ReminderRef, item: Long, done: Boolean) = serialized {
        val task = tasks.getTask(ref.taskId)?.task?.takeIf { ref.matches(it) } ?: return@serialized
        if (ref.due != ref.expectedDue) return@serialized
        val existing = tasks.observeChecklist(ref.taskId).first().firstOrNull { it.id == item } ?: return@serialized
        if (existing.isDone == done) return@serialized
        tasks.setChecklistItemDone(item, done)
        store.record(ReminderEvent.CHECKLIST)
        notifications.post(task, ref, quiet = true)
    }

    internal suspend fun today(): TodaySummary? =
        todaySummary(dao.getAllTasks(), System.currentTimeMillis(), DateUtils.zone)

    internal suspend fun updateOptions(change: (ReminderOptions) -> ReminderOptions) = serialized {
        val old = store.options.value
        val options = change(old)
        store.setOptions(options)
        if (old.minute != options.minute || old.morning != options.morning) {
            store.morningAt = 0L
            armMorning(System.currentTimeMillis())
        }
    }

    private fun armMorning(now: Long) {
        val options = store.options.value
        val zone = DateUtils.zone
        val last = store.lastMorning
        val pending = store.morningAt
        val next = if (options.morningDue(pending, now, zone, last)) pending else options.nextMorning(now, zone, last)
        store.morningAt = next ?: 0L
        if (next == null) {
            alarms.cancelGlobal(ReminderContract.ACTION_MORNING)
            notifications.cancelMorning()
        } else {
            alarms.scheduleGlobal(ReminderContract.ACTION_MORNING, next)
        }
    }

    private suspend fun morningAlarm(at: Long, now: Long) {
        if (at != store.morningAt) return
        val options = store.options.value
        if (options.morningDue(at, now, DateUtils.zone, store.lastMorning)) {
            val summary = todaySummary(dao.getAllTasks(), now, DateUtils.zone)
            if (summary != null) {
                store.record(ReminderEvent.MORNING)
                notifications.morning(summary)
            } else {
                notifications.cancelMorning()
            }
            store.lastMorning = DateUtils.toLocalDate(now)
        }
        armMorning(now)
    }

    internal suspend fun test(count: Int) = serialized {
        alarms.cancelGlobal(ReminderContract.ACTION_TEST)
        notifications.clearTests()
        val run = if (count == 0 || !status().canPost) null else
            ReminderTestRun(System.currentTimeMillis() + ReminderTestRun.FIRST_DELAY_MS, 1, count)
        armTest(run)
    }

    private fun testAlarm(at: Long, now: Long) {
        val run = store.test.value?.takeIf { it.at == at } ?: return
        store.record(ReminderEvent.TEST)
        armTest(if (notifications.test(run)) run.next(now) else null)
    }

    private fun armTest(run: ReminderTestRun?) {
        store.setTest(run)
        if (run == null) alarms.cancelGlobal(ReminderContract.ACTION_TEST)
        else if (!alarms.scheduleGlobal(ReminderContract.ACTION_TEST, run.at)) store.setTest(null)
    }

    private suspend fun serialized(block: suspend () -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock { guarded(block) }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            store.record(ReminderEvent.FAILED)
        }
    }
}
