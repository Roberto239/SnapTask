package com.snaptask.app.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Политика выгрузки тяжёлых офлайн-моделей из памяти.
 *
 * Модели (Qwen, OCR/PARSeq) загружаются лениво и освобождаются после
 * [IDLE_TIMEOUT_MS] бездействия, при уходе приложения в фон
 * (`TRIM_MEMORY_UI_HIDDEN`) и при нехватке памяти. После выгрузки сессия
 * пересоздаётся при следующем использовании. GigaAM в эту политику не входит:
 * в sherpa-onnx 2.0.4 повторное создание recognizer после release() зависает,
 * поэтому голосовая модель остаётся в памяти процесса.
 */
object ModelMemory {
    const val IDLE_TIMEOUT_MS = 3 * 60 * 1000L

    /** Значения `ComponentCallbacks2`: RUNNING_MODERATE=5, RUNNING_LOW=10, ... */
    const val TRIM_MEMORY_RUNNING_LOW = 10
    const val TRIM_MEMORY_UI_HIDDEN = 20

    fun shouldReleaseOnTrim(level: Int): Boolean = level >= TRIM_MEMORY_RUNNING_LOW
}

/**
 * Таймер простоя для одной модели. Потокобезопасен: [touch] перезапускает
 * ожидание, [cancel] отменяет его, [releaseNow] освобождает модель немедленно.
 * Неблокирующий [releaseNow] подходит для вызова из `onTrimMemory`.
 *
 * Каждое событие увеличивает поколение; [onRelease] получает токен поколения
 * и признак принудительной выгрузки. Отложенная по таймауту выгрузка должна
 * проверить актуальность токена через [isCurrent] уже под мьютексом модели,
 * чтобы не выгрузить только что использованную модель; принудительная
 * (`forced=true`) выгрузка выполняется в любом случае.
 */
class IdleModelUnloader(
    private val scope: CoroutineScope,
    private val timeoutMs: Long,
    private val onRelease: (token: Long, forced: Boolean) -> Unit,
) {
    private val lock = Any()
    private var idleJob: Job? = null
    private var generation = 0L

    fun touch() {
        synchronized(lock) {
            idleJob?.cancel()
            generation += 1
            val token = generation
            idleJob = scope.launch {
                delay(timeoutMs)
                onRelease(token, false)
            }
        }
    }

    fun cancel() {
        synchronized(lock) {
            idleJob?.cancel()
            idleJob = null
            generation += 1
        }
    }

    fun releaseNow() {
        val token: Long
        synchronized(lock) {
            idleJob?.cancel()
            idleJob = null
            generation += 1
            token = generation
        }
        onRelease(token, true)
    }

    fun isCurrent(token: Long): Boolean = synchronized(lock) { generation == token }
}
