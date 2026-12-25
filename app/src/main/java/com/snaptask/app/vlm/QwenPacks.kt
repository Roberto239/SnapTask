package com.snaptask.app.vlm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.snaptask.app.BuildConfig
import com.snaptask.app.update.MAX_INDEX_BYTES
import com.snaptask.app.update.PIN_PATH
import com.snaptask.app.update.SignedIndex
import java.io.File

/** Установщик проверяет архив до распаковки. Здесь заново проверяем привязку к подписанному каталогу. */
internal object QwenPacks {
    private val supported = Regex("""qwen3-(?:0\.6|1\.7|4)b/[1-9]\d{0,9}""")
    private val digest = Regex("[0-9a-f]{64}")
    private val allowed = setOf(".sha256", "tokens.txt", "merges.txt", "model.onnx", "model.onnx_data", "config.json")

    data class Pack(val relative: String, val dir: File, val sha256: String)

    fun active(context: Context): Pack? = try {
        val base = context.noBackupFilesDir
        val root = File(base, "model-packs")
        val candidate = installed(root)
        if (candidate == null) null else approved(context, candidate)
    } catch (_: Exception) {
        null
    }

    internal fun installed(root: File): Pack? {
        val privateRoot = root.canonicalFile
        if (privateRoot != File(root.parentFile?.canonicalFile, "model-packs")) return null
        val pointer = File(privateRoot, "active")
        if (!pointer.isFile || pointer.canonicalFile != pointer || pointer.length() !in 1..80) return null
        val relative = pointer.readText().trim()
        if (!supported.matches(relative) || relative.substringAfter('/').toIntOrNull() == null) return null
        val dir = File(privateRoot, relative)
        if (!dir.isDirectory || dir.canonicalFile != dir) return null
        val files = dir.listFiles() ?: return null
        if (files.any { it.name !in allowed || it.canonicalFile != it || !it.isFile }) return null
        val marker = File(dir, ".sha256")
        if (marker.length() != 64L) return null
        val hash = marker.readText().takeIf(digest::matches) ?: return null
        if (File(dir, "tokens.txt").length() !in 1_000_000L..3_000_000L ||
            File(dir, "merges.txt").length() !in 1_200_000L..3_000_000L ||
            File(dir, "model.onnx").length() < 100_000L
        ) return null
        val weights = File(dir, "model.onnx").length() + File(dir, "model.onnx_data").length()
        val range = when {
            relative.startsWith("qwen3-4b/") -> 1_800_000_000L..4_500_000_000L
            relative.startsWith("qwen3-1.7b/") -> 700_000_000L..1_600_000_000L
            else -> 300_000_000L..700_000_000L
        }
        return Pack(relative, dir, hash).takeIf { weights in range }
    }

    private fun approved(context: Context, candidate: Pack): Pack? {
        val index = File(context.noBackupFilesDir, "signed-update.json")
        if (!index.isFile || index.length() !in 2..MAX_INDEX_BYTES) return null
        val pin = context.assets.open(PIN_PATH).use { it.readBytes() }
        val catalog = SignedIndex.read(index.readBytes(), pin)
        if (BuildConfig.VERSION_CODE < catalog.minSupported) return null
        val pack = catalog.packs.singleOrNull { it.relativePath == candidate.relative } ?: return null
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val ram = if (Build.VERSION.SDK_INT >= 34 && memory.advertisedMem > 0) memory.advertisedMem else memory.totalMem
        if (pack.incompatible(BuildConfig.VERSION_CODE, ram) != null) return null
        val size = candidate.dir.listFiles()?.filter { it.name != ".sha256" }?.sumOf { it.length() }
        if (pack.archive.sha256 != candidate.sha256 || size != pack.unpackedSize) return null
        return candidate
    }
}
