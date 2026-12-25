package com.snaptask.app.data.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupArchiveTest {

    private fun tempDir(): File = Files.createTempDirectory("snaptask-backup-test").toFile()

    private fun samplePayload() = BackupPayload(
        exportedAt = 1_700_000_000_000L,
        categories = listOf(
            BackupCategory(id = 1, name = "Работа", color = 0xFF326BE6, sortOrder = 0),
            BackupCategory(id = 2, name = "Дом \"уют\"", color = 0xFF65CFAD, sortOrder = 1),
        ),
        tasks = listOf(
            BackupTask(
                id = 10,
                title = "Оплатить интернет\nи свет",
                notes = "Кавычки \" и \\ обратный слэш, запятая; точка",
                categoryId = 1,
                priority = 2,
                isCompleted = false,
                completedAt = null,
                dueAt = 1_800_000_000_000L,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_100_000L,
                recognizedText = "строка",
                recurrenceUnit = 5,
                reminderOffsets = "1440,60",
                deletedAt = null,
            ),
            BackupTask(
                id = 11,
                title = "Эмодзи 🚀",
                notes = "",
                categoryId = null,
                priority = 1,
                isCompleted = true,
                completedAt = 1_700_000_200_000L,
                dueAt = null,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_200_000L,
                recognizedText = "",
                recurrenceUnit = 0,
                reminderOffsets = "",
                deletedAt = 1_700_000_300_000L,
            ),
        ),
        checklist = listOf(
            BackupChecklistItem(taskId = 10, text = "Молоко", isDone = true, sortOrder = 0),
            BackupChecklistItem(taskId = 10, text = "Хлеб", isDone = false, sortOrder = 1),
        ),
        attachments = listOf(
            BackupAttachment(
                taskId = 10,
                file = "photos/att_1_0.jpg",
                mimeType = "image/jpeg",
                createdAt = 1_700_000_050_000L,
            ),
        ),
    )

    @Test
    fun `backup zip round trips payload and photo bytes`() {
        val sourceDir = tempDir()
        val extractDir = tempDir()
        try {
            val photo = File(sourceDir, "photo.jpg")
            val photoBytes = ByteArray(4096) { index -> (index % 251).toByte() }
            photo.writeBytes(photoBytes)
            val payload = samplePayload()

            val output = ByteArrayOutputStream()
            BackupArchive.write(output, payload, mapOf("photos/att_1_0.jpg" to photo))

            val parsed = BackupArchive.read(ByteArrayInputStream(output.toByteArray()), extractDir)

            assertEquals(payload, parsed.payload)
            val restored = parsed.photos["photos/att_1_0.jpg"]
            assertTrue(restored != null && restored.isFile)
            assertArrayEquals(photoBytes, restored!!.readBytes())
        } finally {
            sourceDir.deleteRecursively()
            extractDir.deleteRecursively()
        }
    }

    @Test
    fun `version one tasks load with safe defaults for new fields`() {
        val old = """{"format":"snaptask-backup","version":1,"categories":[],"checklist":[],"attachments":[],
            "tasks":[{"id":7,"title":"Приём","dueAt":1800000000000,"reminderOffsets":"15"}]}"""
        val task = BackupCodec.decode(old).tasks.single()
        assertEquals("Приём", task.title)
        assertEquals(1_800_000_000_000L, task.dueAt)
        assertEquals("15", task.reminderOffsets)
        assertNull(task.recordingFile)
        assertNull(task.recurrenceUntil)
        assertNull(task.durationMinutes)
        assertEquals(0, task.escalationMinutes)
        assertEquals("", task.syncId)
    }

    @Test
    fun `private snapshot keeps voice bytes and version two schedule fields`() {
        val dir = tempDir()
        try {
            val name = "voice/note_10.m4a"
            val source = File(dir, "note.m4a").apply { writeBytes(byteArrayOf(3, 5, 7, 9)) }
            val original = samplePayload()
            val task = original.tasks.first().copy(
                durationMinutes = 90, recurrenceUntil = 1_900_000_000_000L, yearAnchor = 229,
                escalationMinutes = 10, sharedAt = 1_700_000_500_000L,
                syncId = "b9c9ad84-49d4-48b6-a59b-d3a579dc2d40", recordingFile = name,
            )
            val content = original.copy(tasks = listOf(task), attachments = emptyList())
            val output = ByteArrayOutputStream()
            BackupArchive.write(output, content, mapOf(name to source))
            val read = BackupArchive.read(output.toByteArray().inputStream(), dir)
            assertEquals(2, read.payload.version)
            assertEquals(content, read.payload)
            assertArrayEquals(source.readBytes(), read.recordings.getValue(name).readBytes())
            assertTrue(read.photos.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a missing voice attachment prevents restoration`() {
        val source = samplePayload()
        val task = source.tasks.first().copy(recordingFile = "voice/note_10.m4a")
        val payload = source.copy(tasks = listOf(task), attachments = emptyList())
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("backup.json"))
            it.write(BackupCodec.encode(payload).toByteArray())
        }
        val dir = tempDir()
        try {
            assertThrows(IllegalArgumentException::class.java) {
                BackupArchive.read(zip.toByteArray().inputStream(), dir)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `extra entries are skipped without being extracted`() {
        val payload = samplePayload().copy(attachments = emptyList())
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("future.txt"))
            it.write(byteArrayOf(42))
            it.closeEntry()
            it.putNextEntry(ZipEntry("backup.json"))
            it.write(BackupCodec.encode(payload).toByteArray())
        }
        val dir = tempDir()
        try {
            val parsed = BackupArchive.read(zip.toByteArray().inputStream(), dir)
            assertEquals(payload, parsed.payload)
            assertTrue(parsed.photos.isEmpty() && parsed.recordings.isEmpty())
            assertFalse(File(dir, "future.txt").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `codec handles escaped json characters`() {
        val payload = samplePayload()
        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals(payload, decoded)
    }

    @Test
    fun `read rejects archive without backup json`() {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { out ->
            out.putNextEntry(ZipEntry("photos/att_1_0.jpg"))
            out.write(byteArrayOf(1, 2, 3))
            out.closeEntry()
        }
        val dir = tempDir()
        try {
            val error = runCatching {
                BackupArchive.read(ByteArrayInputStream(zip.toByteArray()), dir)
            }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertTrue(error!!.message!!.contains("backup.json"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `read rejects path traversal photo names`() {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { out ->
            out.putNextEntry(ZipEntry("backup.json"))
            out.write(BackupCodec.encode(samplePayload()).toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("photos/../evil.jpg"))
            out.write(byteArrayOf(1, 2, 3))
            out.closeEntry()
        }
        val dir = tempDir()
        try {
            val error = runCatching {
                BackupArchive.read(ByteArrayInputStream(zip.toByteArray()), dir)
            }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertFalse(File(dir, "evil.jpg").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `decode rejects unknown format and future version`() {
        val wrongFormat = runCatching {
            BackupCodec.decode("""{"format":"other","version":1,"exportedAt":0,"categories":[],"tasks":[],"checklist":[],"attachments":[]}""")
        }.exceptionOrNull()
        assertTrue(wrongFormat is IllegalArgumentException)

        val future = runCatching {
            BackupCodec.decode("""{"format":"snaptask-backup","version":99,"exportedAt":0,"categories":[],"tasks":[],"checklist":[],"attachments":[]}""")
        }.exceptionOrNull()
        assertTrue(future is IllegalArgumentException)
        assertTrue(future!!.message!!.contains("99"))

        val broken = runCatching { BackupCodec.decode("{not json") }.exceptionOrNull()
        assertTrue(broken is IllegalArgumentException)
    }
}
