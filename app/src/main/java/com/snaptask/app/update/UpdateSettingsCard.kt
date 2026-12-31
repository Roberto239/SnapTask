package com.snaptask.app.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.vlm.ModelChoice
import com.snaptask.app.ui.components.SnapOutlinedButton

@Composable
fun UpdateSettingsCard() {
    val vm: UpdateViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val release by vm.release.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val message by vm.installMessage.collectAsStateWithLifecycle()
    val ready = !state.loading && state.step == null && !checking && !pending
    InstallationDialogs(vm, ready)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Обновления", style = MaterialTheme.typography.titleMedium)
            Detail("SnapTask")
            val next = release
            if (next != null && next.apk.sha256 != state.installedSha) {
                Text(
                    "Доступно обновление · ${size(next.apk.size)}",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(next.changelog, style = MaterialTheme.typography.bodyMedium)
                Detail("Перед установкой будет создана резервная копия. Установку нужно подтвердить в Android.")
                DownloadButton(
                    next.apk, state, ready, "Скачать и установить", "Установить",
                    start = { vm.install(next) }, remove = vm::removePartial,
                )
            }
            SnapOutlinedButton(onClick = vm::checkNow, enabled = ready) {
                Text(if (checking) "Проверка…" else "Проверить обновления")
            }
            if (state.step != null) Progress(state, vm::stop)
            state.notice?.let { Detail(it) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            message?.let { Detail(it) }
            if (!state.loading && !state.configured) {
                Detail("В этой сборке нет открытого ключа. Проверка и загрузка обновлений недоступны.")
            }
            Option("Проверять раз в день", state.daily, ready && (state.configured || state.daily), vm::daily)
            Detail("В фоне загружается только список выпусков с GitHub, по безлимитной сети.")
            Option("Скачивать только по Wi-Fi", state.wifiOnly, ready, vm::wifiOnly)
            if (state.active != null || !next?.packs.isNullOrEmpty()) {
                HorizontalDivider()
                Text("Офлайн-модели", style = MaterialTheme.typography.titleSmall)
                val canUsePack = state.installed.contains(ModelChoice.PACK_17B) && state.ramBytes >= 6_000_000_000L
                Detail("Активна: ${if (state.selectedModel == ModelChoice.PACK_17B && canUsePack) "Qwen3-1.7B" else "Qwen3-0.6B"}")
                if (state.active != null) {
                    if (state.selectedModel == ModelChoice.PACK_17B) {
                        SnapOutlinedButton(onClick = vm::chooseBuiltIn, enabled = ready) { Text("Выбрать Qwen3-0.6B") }
                    } else {
                        SnapOutlinedButton(onClick = vm::choosePack, enabled = ready && canUsePack) { Text("Выбрать Qwen3-1.7B") }
                    }
                    SnapOutlinedButton(onClick = vm::builtIn, enabled = ready) { Text("Отключить пакет 1.7B") }
                }
                next?.packs?.forEach { pack ->
                    Text("${pack.id} · v${pack.version} · ${size(pack.archive.size)}")
                    val blocked = pack.incompatible(state.ramBytes)
                    when {
                        blocked != null -> Detail(blocked)
                        pack.relativePath in state.installed -> {
                            if (pack.relativePath == ModelChoice.PACK_17B) {
                                SnapOutlinedButton(
                                    onClick = {
                                        if (state.selectedModel == pack.relativePath) vm.chooseBuiltIn() else vm.choosePack()
                                    },
                                    enabled = ready && blocked == null,
                                ) {
                                    Text(if (state.selectedModel == pack.relativePath) "Выбрать Qwen3-0.6B" else "Выбрать Qwen3-1.7B")
                                }
                            } else Detail("Пакет установлен")
                        }
                        else -> {
                            Detail("После распаковки: ${size(pack.unpackedSize)}. Требуется ${pack.ramGb} ГБ ОЗУ.")
                            DownloadButton(
                                pack.archive, state, ready, "Скачать модель", "Распаковать модель",
                                start = { vm.pack(pack) }, remove = vm::removePartial,
                            )
                        }
                    }
                }
            }
            if (pending) {
                SnapOutlinedButton(onClick = vm::abortInstall) { Text("Отменить установку") }
            }
        }
    }
}

@Composable
private fun InstallationDialogs(vm: UpdateViewModel, ready: Boolean) {
    val context = LocalContext.current
    val permission by vm.requestPermission.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val confirmation by vm.confirmation.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.permissionResult()
    }
    LaunchedEffect(permission, ready) {
        if (ready && permission && vm.requestPermission.compareAndSet(true, false)) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            try {
                launcher.launch(intent)
            } catch (_: RuntimeException) {
                vm.permissionResult()
            }
        }
    }
    LaunchedEffect(confirmation) {
        val intent = confirmation ?: return@LaunchedEffect
        if (vm.confirmation.compareAndSet(intent, null)) {
            try {
                context.startActivity(intent)
            } catch (_: RuntimeException) {
                vm.abortInstall()
            }
        }
    }
}

@Composable
private fun DownloadButton(
    asset: Artifact,
    state: UpdateState,
    ready: Boolean,
    downloadLabel: String,
    verifiedLabel: String,
    start: () -> Unit,
    remove: (Artifact) -> Unit,
) {
    val saved = state.saved[asset.fileName] ?: 0L
    val title = when (saved) {
        0L -> downloadLabel
        asset.size -> verifiedLabel
        else -> "Продолжить · ${size(saved)} из ${size(asset.size)}"
    }
    Button(onClick = start, enabled = ready) { Text(title) }
    if (saved > 0 && ready) SnapOutlinedButton(onClick = { remove(asset) }) { Text("Удалить загрузку") }
}

@Composable
private fun Progress(state: UpdateState, stop: (Boolean) -> Unit) {
    val done = state.progress
    val asset = state.downloading
    Detail(state.step.orEmpty())
    if (asset != null && done != null) {
        LinearProgressIndicator(progress = { done.toFloat() / asset.size }, modifier = Modifier.fillMaxWidth())
        Detail("${size(done)} из ${size(asset.size)}")
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (asset != null) Row {
        SnapOutlinedButton(onClick = { stop(false) }) { Text("Пауза") }
        SnapOutlinedButton(onClick = { stop(true) }) { Text("Отмена") }
    }
}

@Composable
private fun Option(label: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(value, onCheckedChange = change, enabled = enabled)
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)
