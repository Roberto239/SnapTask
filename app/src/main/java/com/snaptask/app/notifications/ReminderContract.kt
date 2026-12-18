package com.snaptask.app.notifications

object ReminderContract {

    const val CHANNEL_ID = "snaptask_reminders"

    const val ACTION_REMINDER = "com.snaptask.app.action.REMINDER"
    const val ACTION_SNOOZE_FIRE = "com.snaptask.app.action.SNOOZE_FIRE"
    const val ACTION_COMPLETE = "com.snaptask.app.action.COMPLETE"
    const val ACTION_SNOOZE = "com.snaptask.app.action.SNOOZE"
    const val ACTION_OPEN_TASK = "com.snaptask.app.action.OPEN_TASK"

    const val EXTRA_TASK_ID = "com.snaptask.app.extra.TASK_ID"
    const val EXTRA_TITLE = "com.snaptask.app.extra.TITLE"
    const val EXTRA_TEXT = "com.snaptask.app.extra.TEXT"

    const val SNOOZE_DELAY_MS = 10 * 60 * 1000L
    private const val SNOOZE_REQUEST_OFFSET = 100_000

    fun reminderRequestCode(taskId: Long): Int = taskId.toInt()

    fun snoozeRequestCode(taskId: Long): Int =
        taskId.toInt() + SNOOZE_REQUEST_OFFSET
}
