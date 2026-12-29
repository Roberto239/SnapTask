package com.snaptask.app.vlm

import android.app.ActivityManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.update.Artifact
import com.snaptask.app.update.ModelPack
import com.snaptask.app.update.PackStorage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Проверка выбора основной модели 1.7B и переключения на встроенную 0.6B без запуска весов. */
@RunWith(AndroidJUnit4::class)
class ModelSwitchDeviceTest {
    @Test
    fun switchBetweenSeventeenAndSixHundredMillion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName == "com.snaptask.app.testbed")
        val sha = "041526033a8dd49a5c5b481e14f857aefdfad13dbd3e0bf126f9fa8eba10167b"
        val archive = File(context.noBackupFilesDir, "update-downloads/$sha.zip")
        assumeTrue("Staged 1.7B pack required", archive.isFile)

        ModelChoice.select(context, ModelChoice.PACK_17B)
        assertEquals(ModelChoice.PACK_17B, ModelChoice.selected(context))

        val storage = PackStorage(File(context.noBackupFilesDir, "model-packs"))
        val pack = ModelPack(
            id = "qwen3-1.7b", version = 1, unpackedSize = 1412137397L,
            archive = Artifact(
                "https://github.com/Roberto239/SnapTask/releases/download/v1.5.0/$sha.zip",
                1412137707L, sha,
            ),
        )
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val ram = if (Build.VERSION.SDK_INT >= 34 && memory.advertisedMem > 0) memory.advertisedMem else memory.totalMem
        assumeTrue("Need >= 6 GB RAM", ram >= 6_000_000_000L)
        if (!storage.installed(pack)) storage.activate(pack, archive, ram) { }
        assertEquals(ModelChoice.PACK_17B, QwenPacks.active(context)?.relative)

        ModelChoice.select(context, ModelChoice.BUILTIN_06B)
        assertEquals(ModelChoice.BUILTIN_06B, ModelChoice.selected(context))
        assertEquals(ModelChoice.PACK_17B, QwenPacks.active(context)?.relative)

        ModelChoice.select(context, ModelChoice.PACK_17B)
        assertEquals(ModelChoice.PACK_17B, ModelChoice.selected(context))
        storage.useBuiltIn()
        assertEquals(null, QwenPacks.active(context))
    }
}
