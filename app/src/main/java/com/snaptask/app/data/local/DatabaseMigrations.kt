package com.snaptask.app.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Версия 2: категории, приоритеты, сроки, повторения, чек-листы,
 * напоминания и вложения.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `categories` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `color` INTEGER NOT NULL,
                `sortOrder` INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name` ON `categories` (`name`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tasks_new` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `title` TEXT NOT NULL,
                `notes` TEXT NOT NULL,
                `categoryId` INTEGER,
                `priority` INTEGER NOT NULL,
                `isCompleted` INTEGER NOT NULL,
                `completedAt` INTEGER,
                `dueAt` INTEGER,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `recognizedText` TEXT NOT NULL,
                `recurrenceUnit` INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO `tasks_new` (
                `id`, `title`, `notes`, `categoryId`, `priority`, `isCompleted`,
                `completedAt`, `dueAt`, `createdAt`, `updatedAt`, `recognizedText`,
                `recurrenceUnit`
            )
            SELECT `id`, `title`, `notes`, NULL, 1, `isCompleted`,
                   NULL, NULL, `createdAt`, `createdAt`, '', 0
            FROM `tasks`
            """.trimIndent(),
        )
        db.execSQL("DROP TABLE `tasks`")
        db.execSQL("ALTER TABLE `tasks_new` RENAME TO `tasks`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_categoryId` ON `tasks` (`categoryId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_isCompleted` ON `tasks` (`isCompleted`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_dueAt` ON `tasks` (`dueAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_createdAt` ON `tasks` (`createdAt`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `checklist_items` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `taskId` INTEGER NOT NULL,
                `text` TEXT NOT NULL,
                `isDone` INTEGER NOT NULL,
                `sortOrder` INTEGER NOT NULL,
                FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_checklist_items_taskId` ON `checklist_items` (`taskId`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `reminders` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `taskId` INTEGER NOT NULL,
                `triggerAt` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_taskId` ON `reminders` (`taskId`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `attachments` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `taskId` INTEGER NOT NULL,
                `uri` TEXT NOT NULL,
                `mimeType` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_taskId` ON `attachments` (`taskId`)")
    }
}

/**
 * Версия 3: корзина — мягкое удаление и восстановление задач.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `deletedAt` INTEGER")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_deletedAt` ON `tasks` (`deletedAt`)")
    }
}

/**
 * Версия 4: несколько напоминаний на задачу (смещения в минутах до срока).
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `tasks` ADD COLUMN `reminderOffsets` TEXT NOT NULL DEFAULT ''",
        )
    }
}

/** Leave all existing due times, attachments, checklist IDs and trash entries intact. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tasks ADD COLUMN durationMinutes INTEGER")
        db.execSQL("ALTER TABLE tasks ADD COLUMN recurrenceUntil INTEGER")
        db.execSQL("ALTER TABLE tasks ADD COLUMN yearAnchor INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE tasks ADD COLUMN escalationMinutes INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE tasks ADD COLUMN voicePath TEXT")
        db.execSQL("ALTER TABLE tasks ADD COLUMN sharedAt INTEGER")
        db.execSQL("ALTER TABLE tasks ADD COLUMN syncId TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE tasks SET syncId=lower(hex(randomblob(16)))")
        db.execSQL(
            """UPDATE tasks SET yearAnchor=CAST(strftime('%m%d', dueAt/1000, 'unixepoch','localtime') AS INTEGER)
                WHERE recurrenceUnit=6 AND dueAt IS NOT NULL AND dueAt BETWEEN 0 AND 253402300799000""",
        )
    }
}

val SNAP_TASK_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
