package com.snaptask.app.data.local

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Re-create each published schema from Room's exported SQL. Room itself validates the upgrade. */
@RunWith(AndroidJUnit4::class)
class MigrationsTest {
    @Test
    fun allPublishedSchemasUpgradeInPlace() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        for (version in 1..4) {
            val name = "migration-test-$version.db"
            context.deleteDatabase(name)
            try {
                val path = "${SnapTaskDatabase::class.java.name}/$version.json"
                val schema = instrumentation.context.assets.open(path).bufferedReader().use {
                    JSONObject(it.readText()).getJSONObject("database")
                }
                context.openOrCreateDatabase(name, 0, null).use { db ->
                    db.install(schema)
                    db.version = version
                    if (version == 1) {
                        db.execSQL("INSERT INTO tasks VALUES (1,'Зачёт','ауд. 5',0,1000)")
                    } else {
                        db.execSQL(
                            """INSERT INTO tasks(id,title,notes,isCompleted,createdAt,updatedAt,priority,
                               recognizedText,recurrenceUnit,dueAt)
                               VALUES (1,'Зачёт','ауд. 5',0,1000,1234,2,'семинар',6,1800000000000)""",
                        )
                        db.execSQL("INSERT INTO checklist_items VALUES(9,1,'Билет',1,0)")
                        db.execSQL("INSERT INTO attachments VALUES(2,1,'old.jpg','image/jpeg',1)")
                    }
                    if (version >= 4) db.execSQL("UPDATE tasks SET reminderOffsets='60,15'")
                }
                val room = Room.databaseBuilder(context, SnapTaskDatabase::class.java, name)
                    .addMigrations(*SNAP_TASK_MIGRATIONS).build()
                try {
                    val row = requireNotNull(room.taskDao().getTask(1))
                    assertEquals("Зачёт", row.task.title)
                    assertEquals("ауд. 5", row.task.notes)
                    assertFalse(row.task.isCompleted)
                    assertEquals(0, row.task.escalationMinutes)
                    assertNull(row.task.recurrenceUntil)
                    assertNull(row.task.voicePath)
                    assertTrue(row.task.syncId.isNotBlank())
                    assertEquals(if (version == 4) "60,15" else "", row.task.reminderOffsets)
                    if (version >= 2) {
                        assertEquals("семинар", row.task.recognizedText)
                        assertEquals(1, row.checklistTotal)
                        assertEquals(1, row.checklistDone)
                        assertEquals(9L, room.checklistDao().getForTask(1).single().id)
                        assertEquals("old.jpg", room.attachmentDao().getForTask(1).single().uri)
                        assertTrue(row.task.yearAnchor > 0)
                    }
                } finally {
                    room.close()
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }

    private fun SQLiteDatabase.install(schema: JSONObject) {
        val tables = schema.getJSONArray("entities")
        for (i in 0 until tables.length()) {
            val entry = tables.getJSONObject(i)
            fun execute(sql: String) = execSQL(sql.replace("\${TABLE_NAME}", entry.getString("tableName")))
            execute(entry.getString("createSql"))
            val indices = entry.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) execute(indices.getJSONObject(j).getString("createSql"))
        }
        // Room verifies this master row on open before/after running migrations.
        execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        execSQL(
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?)",
            arrayOf(schema.getString("identityHash")),
        )
    }
}
