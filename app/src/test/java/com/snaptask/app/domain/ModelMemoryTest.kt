package com.snaptask.app.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelMemoryTest {

    @Test
    fun `trim policy releases on low memory and ui hidden only`() {
        assertFalse(ModelMemory.shouldReleaseOnTrim(0))
        assertFalse(ModelMemory.shouldReleaseOnTrim(5)) // RUNNING_MODERATE
        assertTrue(ModelMemory.shouldReleaseOnTrim(10)) // RUNNING_LOW
        assertTrue(ModelMemory.shouldReleaseOnTrim(15))
        assertTrue(ModelMemory.shouldReleaseOnTrim(ModelMemory.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(ModelMemory.shouldReleaseOnTrim(80))
        assertEquals(3 * 60 * 1000L, ModelMemory.IDLE_TIMEOUT_MS)
    }

    @Test
    fun `idle release fires only after timeout with non forced flag`() = runTest {
        val releases = mutableListOf<Pair<Long, Boolean>>()
        val unloader = IdleModelUnloader(this, 1_000L) { token, forced ->
            releases += token to forced
        }
        unloader.touch()
        advanceTimeBy(999)
        runCurrent()
        assertTrue(releases.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, releases.size)
        assertFalse(releases.single().second)
        assertTrue(unloader.isCurrent(releases.single().first))
    }

    @Test
    fun `touch postpones idle release`() = runTest {
        val releases = mutableListOf<Pair<Long, Boolean>>()
        val unloader = IdleModelUnloader(this, 1_000L) { token, forced ->
            releases += token to forced
        }
        unloader.touch()
        advanceTimeBy(600)
        runCurrent()
        unloader.touch()
        advanceTimeBy(600)
        runCurrent()
        assertTrue(releases.isEmpty())

        advanceTimeBy(400)
        runCurrent()
        assertEquals(1, releases.size)
        assertFalse(releases.single().second)
    }

    @Test
    fun `touch after timeout invalidates fired token`() = runTest {
        var firedToken = -1L
        val unloader = IdleModelUnloader(this, 1_000L) { token, _ -> firedToken = token }
        unloader.touch()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(firedToken > 0)
        assertTrue(unloader.isCurrent(firedToken))

        unloader.touch()
        assertFalse(unloader.isCurrent(firedToken))
    }

    @Test
    fun `cancel prevents scheduled release`() = runTest {
        var count = 0
        val unloader = IdleModelUnloader(this, 1_000L) { _, _ -> count += 1 }
        unloader.touch()
        advanceTimeBy(500)
        unloader.cancel()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(0, count)
    }

    @Test
    fun `releaseNow fires immediately and cancels pending timer`() = runTest {
        val releases = mutableListOf<Pair<Long, Boolean>>()
        val unloader = IdleModelUnloader(this, 1_000L) { token, forced ->
            releases += token to forced
        }
        unloader.touch()
        unloader.releaseNow()
        assertEquals(1, releases.size)
        assertTrue(releases.single().second)

        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, releases.size)
    }
}
