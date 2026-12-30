package com.snaptask.app.update

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.vlm.ModelChoice
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class UpdateState(
    val loading: Boolean = true,
    val configured: Boolean = false,
    val daily: Boolean = false,
    val wifiOnly: Boolean = true,
    val ramBytes: Long = 0,
    val active: String? = null,
    val selectedModel: String = ModelChoice.PACK_17B,
    val installedSha: String = "",
    val installed: Set<String> = emptySet(),
    val saved: Map<String, Long> = emptyMap(),
    val step: String? = null,
    val progress: Long? = null,
    val downloading: Artifact? = null,
    val error: String? = null,
    val notice: String? = null,
)

@HiltViewModel
internal class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: UpdateCatalog,
    private val installer: ApkInstaller,
) : ViewModel() {
    val state = MutableStateFlow(UpdateState())
    val release = catalog.release
    val checking = catalog.checking
    val pending = installer.pending
    val confirmation = installer.confirmation
    val installMessage = installer.message
    val requestPermission = MutableStateFlow(false)
    private val downloads = Downloads(context)
    private val packs = PackStorage(File(context.noBackupFilesDir, "model-packs"))
    private var work: Job? = null
    @Volatile private var discard = false
    private var awaitingGrant: Release? = null

    init {
        run("Чтение настроек") {
            catalog.cached()
            val memory = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
            val ram = if (Build.VERSION.SDK_INT >= 34 && memory.advertisedMem > 0) {
                memory.advertisedMem
            } else {
                memory.totalMem
            }
            val installedSha = runCatching { installer.installedSha256() }.getOrDefault("")
            state.update {
                it.copy(
                    configured = catalog.configured(), ramBytes = ram, installedSha = installedSha,
                    selectedModel = ModelChoice.selected(context),
                )
            }
            installer.restore()
            packs.cleanup()
            downloads.cleanup(release.value)
            release.value?.takeIf { it.apk.sha256 == installedSha }?.let {
                downloads.file(it.apk).delete()
            }
        }
    }

    fun checkNow() = run("Проверка подписи выпуска") {
        val next = catalog.checkNow()
        downloads.cleanup(next)
        if (next.apk.sha256 == state.value.installedSha) notice("Установлена последняя версия.")
    }

    fun daily(enabled: Boolean) = run("Сохранение настроек") { catalog.setDaily(enabled) }
    fun wifiOnly(enabled: Boolean) = run("Сохранение настроек") {
        catalog.prefs.edit().putBoolean("wifi", enabled).apply()
    }

    fun install(next: Release) = run("Подготовка APK", next.apk) {
        if (next.apk.sha256 == state.value.installedSha) {
            throw UpdateFailure("Установлена последняя версия.")
        }
        if (next != release.value) {
            throw UpdateFailure("Выпуск изменился. Проверьте обновления снова.")
        }
        val apk = obtain(next.apk, next.apk.size)
        step("Проверка приложения и подписи APK")
        installer.validate(apk, next)
        currentCoroutineContext().ensureActive()
        if (!installer.canInstall()) {
            awaitingGrant = next
            requestPermission.value = true
            notice("Разрешите установку из SnapTask в настройках Android.")
        } else {
            if (next != release.value) throw UpdateFailure("Выпуск изменился. Проверьте обновления снова.")
            step("Резервная копия и подготовка установки", cancellable = false)
            installer.install(apk, next)
        }
    }

    fun permissionResult() {
        val release = awaitingGrant ?: return
        awaitingGrant = null
        if (installer.canInstall()) install(release)
        else state.update { it.copy(notice = null, error = "Разрешение на установку не получено.") }
    }

    fun abortInstall() = installer.abort()

    fun pack(pack: ModelPack) = run("Подготовка модели", pack.archive) {
        val ram = state.value.ramBytes
        pack.incompatible(ram)?.let { throw UpdateFailure(it) }
        if (release.value?.packs?.contains(pack) != true) throw UpdateFailure("Проверьте список моделей снова.")
        val archive = if (packs.installed(pack)) downloads.file(pack.archive)
            else obtain(pack.archive, pack.unpackedSize)
        step("Распаковка и активация модели")
        val job = currentCoroutineContext()
        if (release.value?.packs?.contains(pack) != true) throw UpdateFailure("Список моделей изменился.")
        try {
            packs.activate(pack, archive, ram) { job.ensureActive() }
        } catch (_: ZipException) {
            archive.delete()
            throw UpdateFailure("Повреждённый архив модели удалён.")
        }
        archive.delete()
        if (pack.relativePath == ModelChoice.PACK_17B) ModelChoice.select(context, ModelChoice.PACK_17B)
        notice("Выбрана ${pack.id}. Если модель уже была загружена, перезапустите приложение.")
    }

    fun builtIn() = run("Переключение модели") {
        packs.useBuiltIn()
        ModelChoice.select(context, ModelChoice.BUILTIN_06B)
        notice("Выбрана встроенная модель Qwen3-0.6B.")
    }

    fun chooseBuiltIn() = run("Переключение модели") {
        ModelChoice.select(context, ModelChoice.BUILTIN_06B)
        notice("Выбрана встроенная модель Qwen3-0.6B.")
    }

    fun choosePack() = run("Переключение модели") {
        val pack = release.value?.packs?.firstOrNull { it.id == "qwen3-1.7b" }
            ?: throw UpdateFailure("Пакет 1.7B отсутствует в подписанном каталоге.")
        pack.incompatible(state.value.ramBytes)?.let { throw UpdateFailure(it) }
        if (!packs.installed(pack)) throw UpdateFailure("Сначала скачайте и распакуйте пакет 1.7B.")
        ModelChoice.select(context, pack.relativePath)
        notice("Выбрана основная модель Qwen3-1.7B.")
    }

    fun removePartial(asset: Artifact) = run("Удаление файла") {
        val file = downloads.file(asset)
        if (file.exists() && !file.delete()) throw UpdateFailure("Не удалось удалить файл.")
    }

    fun stop(delete: Boolean) {
        if (state.value.downloading != null) {
            discard = delete
            work?.cancel()
            step("Остановка загрузки", cancellable = false)
        }
    }

    private suspend fun obtain(asset: Artifact, extraBytes: Long) =
        downloads.obtain(asset, extraBytes, state.value.wifiOnly, progress = { count ->
            state.update { it.copy(step = "Загрузка", progress = count) }
        }, verifying = { step("Проверка SHA-256") })

    private fun step(text: String, cancellable: Boolean = true) = state.update {
        it.copy(step = text, progress = null, downloading = it.downloading.takeIf { cancellable })
    }

    private fun notice(text: String) = state.update { it.copy(notice = text) }

    private fun run(label: String, asset: Artifact? = null, operation: suspend () -> Unit) {
        if (work?.isActive == true || state.value.step != null) return
        discard = false
        state.update { it.copy(step = label, downloading = asset, error = null, notice = null) }
        work = viewModelScope.launch(Dispatchers.IO) {
            transferLock.withLock {
                try {
                    operation()
                } catch (e: CancellationException) {
                    if (discard && asset != null) downloads.file(asset).delete()
                    notice(if (discard) "Загрузка отменена." else "Загрузка приостановлена.")
                    throw e
                } catch (e: Exception) {
                    val reason = when (e) {
                        is UpdateFailure -> e.reason
                        is IOException -> "Проверьте соединение и свободное место. Загрузку можно продолжить."
                        else -> "Не удалось выполнить операцию. Проверьте настройки Android."
                    }
                    state.update { it.copy(error = reason) }
                } finally {
                    val latest = release.value
                    val assets = latest?.let { listOf(it.apk) + it.packs.map(ModelPack::archive) }.orEmpty()
                    val active = packs.active()
                    val installed = latest?.packs.orEmpty().filter(packs::installed).map { it.relativePath }.toSet()
                    val saved = assets.associate { it.fileName to downloads.file(it).length() }
                    state.update {
                        it.copy(
                            loading = false, step = null, progress = null, downloading = null,
                            daily = catalog.prefs.getBoolean("daily", false),
                            wifiOnly = catalog.prefs.getBoolean("wifi", true),
                            active = active, selectedModel = ModelChoice.selected(context),
                            installed = installed, saved = saved,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        // A second settings screen must not read or clean a previous screen's partially written file.
        val transferLock = Mutex()
    }
}
