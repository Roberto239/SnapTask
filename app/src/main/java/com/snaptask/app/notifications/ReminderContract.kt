package com.snaptask.app.notifications

object ReminderContract {

    const val CHANNEL_ID = "snaptask_reminders"
    const val PIN_CHANNEL_ID = "snaptask_next"
    const val MORNING_CHANNEL_ID = "snaptask_morning"

    const val ACTION_REMINDER = "com.snaptask.app.action.REMINDER"
    const val ACTION_SNOOZE_FIRE = "com.snaptask.app.action.SNOOZE_FIRE"
    const val ACTION_COMPLETE = "com.snaptask.app.action.COMPLETE"
    const val ACTION_SNOOZE = "com.snaptask.app.action.SNOOZE"
    const val ACTION_OPEN_TASK = "com.snaptask.app.action.OPEN_TASK"
    const val ACTION_SPEAK_TODAY = "com.snaptask.app.action.SPEAK_TODAY"
    internal const val ACTION_OPTIONS = "com.snaptask.app.action.REMINDER_OPTIONS"
    internal const val ACTION_LISTEN = "com.snaptask.app.action.LISTEN"
    internal const val ACTION_MORNING = "com.snaptask.app.action.MORNING"
    internal const val ACTION_TEST = "com.snaptask.app.action.TEST_REMINDER"

    const val EXTRA_TASK_ID = "com.snaptask.app.extra.TASK_ID"
    const val EXTRA_TITLE = "com.snaptask.app.extra.TITLE"
    const val EXTRA_TEXT = "com.snaptask.app.extra.TEXT"
    const val EXTRA_REMINDER_SLOT = "com.snaptask.app.extra.REMINDER_SLOT"
    const val EXTRA_REMINDER_OFFSET = "com.snaptask.app.extra.REMINDER_OFFSET"
    const val EXTRA_SNOOZE_PRESET = "com.snaptask.app.extra.SNOOZE_PRESET"
    internal const val EXTRA_TRIGGER = "com.snaptask.app.extra.TRIGGER_AT"
    internal const val EXTRA_DUE = "com.snaptask.app.extra.DUE"
    internal const val EXTRA_EXPECTED_DUE = "com.snaptask.app.extra.EXPECTED_DUE"

    const val SNOOZE_DELAY_MS = 15 * 60 * 1000L

    private const val SNOOZE_REQUEST_OFFSET = 100_000
    private const val REMINDER_SLOT_STEP = 200_000

    /**
     * Код запроса будильника. Слот 0 — основное напоминание (совместимо с
     * версиями до 1.2.0), слоты 1..3 — дополнительные напоминания.
     */
    fun reminderRequestCode(taskId: Long, slot: Int = 0): Int =
        taskId.toInt() + slot.coerceAtLeast(0) * REMINDER_SLOT_STEP

    fun snoozeRequestCode(taskId: Long): Int =
        taskId.toInt() + SNOOZE_REQUEST_OFFSET
}
