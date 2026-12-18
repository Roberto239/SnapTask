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
            assertFalse(File(dir.parentFile, "evil.jpg").exists())
            assertFalse(File(dir, "evil.jpg").exists())
        } finally {
            dir.deleteRecursively()
            File(dir.parentFile, "evil.jpg").delete()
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
