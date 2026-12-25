package com.snaptask.app.update

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

/** Immutable, versioned directories and a separate atomic pointer: a failed extraction cannot
 * replace the running model. Never extract a caller-supplied path, directory or executable. */
internal class PackStorage(private val root: File) {
    private val pointer get() = File(root, "active")
    private val staging get() = File(root, ".staging")
    private val temporaryPointer get() = File(root, ".active.tmp")

    fun active(): String? = pointer.takeIf { it.isFile && it.length() <= 80 }?.readText()?.trim()
        ?.takeIf { Regex("""qwen3-(?:0\.6|1\.7|4)b/[1-9]\d{0,9}""").matches(it) }

    fun cleanup() {
        staging.deleteRecursively()
        temporaryPointer.delete()
    }

    fun useBuiltIn() {
        if (pointer.exists() && !pointer.delete()) throw UpdateFailure("Не удалось отключить пакет.")
    }

    fun installed(pack: ModelPack): Boolean {
        val directory = File(root, pack.relativePath)
        val digest = File(directory, ".sha256")
        return digest.isFile && digest.length() == 64L && digest.readText() == pack.archive.sha256 &&
            required.all { File(directory, it).length() > 0 }
    }

    /** Caller holds the transfer lock and has checked the archive against the signed SHA-256. */
    fun activate(
        pack: ModelPack,
        archive: File,
        appVersion: Int,
        ramBytes: Long,
        checkCancelled: () -> Unit,
    ) {
        pack.incompatible(appVersion, ramBytes)?.let { throw UpdateFailure(it) }
        val destination = File(root, pack.relativePath)
        val parent = checkNotNull(destination.parentFile)
        if (parent.listFiles().orEmpty().any { it.isDirectory && (it.name.toIntOrNull() ?: 0) > pack.version }) {
            throw UpdateFailure("Уже установлена более новая версия модели.")
        }
        cleanup()
        try {
            if (!installed(pack)) {
                if (destination.exists()) throw UpdateFailure("Версия модели уже занята другим пакетом.")
                check(staging.mkdirs())
                requireStorage(staging, pack.unpackedSize)
                extract(archive, pack.unpackedSize, checkCancelled)
                File(staging, ".sha256").writeText(pack.archive.sha256)
                parent.mkdirs()
                checkCancelled()
                Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            FileOutputStream(temporaryPointer).use {
                it.write(pack.relativePath.toByteArray())
                it.fd.sync()
            }
            checkCancelled()
            Files.move(
                temporaryPointer.toPath(), pointer.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
            )
        } finally {
            cleanup()
        }
    }

    private fun extract(archive: File, expectedSize: Long, checkCancelled: () -> Unit) {
        val files = mutableSetOf<String>()
        var total = 0L
        ZipInputStream(archive.inputStream().buffered(128 * 1024)).use { zip ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                checkCancelled()
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory || name !in allowed || !files.add(name)) invalid()
                val limit = when (name) {
                    "tokens.txt", "merges.txt" -> 32L * 1024 * 1024
                    "config.json" -> 1024L * 1024
                    else -> expectedSize
                }
                if (entry.size > minOf(limit, expectedSize - total)) invalid()
                FileOutputStream(File(staging, name)).use { output ->
                    var written = 0L
                    while (true) {
                        checkCancelled()
                        val count = zip.read(buffer)
                        if (count < 0) break
                        written += count
                        total += count
                        if (written > limit || total > expectedSize) invalid()
                        output.write(buffer, 0, count)
                    }
                    if (written == 0L) invalid()
                    output.fd.sync()
                }
                zip.closeEntry()
            }
        }
        if (total != expectedSize || !files.containsAll(required)) invalid()
    }

    private fun invalid(): Nothing = throw UpdateFailure("Неверный состав или размер пакета Qwen.")

    private companion object {
        val required = setOf("model.onnx", "tokens.txt", "merges.txt")
        val allowed = required + setOf("model.onnx_data", "config.json")
    }
}
