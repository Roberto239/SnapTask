package com.snaptask.app.notifications

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.audio.ListenButton
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.SnoozePreset
import com.snaptask.app.ui.AppViewModel
import com.snaptask.app.ui.components.SnapOutlinedButton
import com.snaptask.app.ui.theme.SnapTaskTheme
import com.snaptask.app.ui.util.formatDateTime
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Explicit, non-exported destination for notification actions; no broadcast trampoline. */
@AndroidEntryPoint
class ReminderActionsActivity : ComponentActivity() {
    @Inject lateinit var tasks: TasksRepository
    @Inject lateinit var coordinator: ReminderCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val today = intent.action == ReminderContract.ACTION_SPEAK_TODAY
        val ref = intent.reminderRef()
        if (!today && ref == null) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            val theme by hiltViewModel<AppViewModel>().themeMode.collectAsStateWithLifecycle()
            SnapTaskTheme(theme) {
                Scaffold { insets ->
                    Column(
                        modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("SnapTask", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { finish() }) { Text("Закрыть") }
                        }
                        if (today) Today() else Details(checkNotNull(ref))
                    }
                }
            }
        }
    }

    @Composable
    private fun Today() {
        var text by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                text = coordinator.today()?.text ?: "Сегодня нет запланированных задач."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            }
        }
        Text("Что сегодня?", style = MaterialTheme.typography.headlineSmall)
        val value = text
        when {
            error -> Text("Не удалось загрузить задачи.")
            value == null -> CircularProgressIndicator()
            else -> {
                ListenButton(text = value, autoPlay = true)
                LazyColumn { item { Text(value, style = MaterialTheme.typography.bodyLarge) } }
            }
        }
    }

    private data class Content(val task: TaskEntity?, val items: List<ChecklistItemEntity>)

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Details(reference: ReminderRef) {
        val content by remember(reference) {
            combine(tasks.observeTask(reference.taskId), tasks.observeChecklist(reference.taskId)) { row, items ->
                Content(row?.task, items)
            }
        }.collectAsStateWithLifecycle(initialValue = null)
        val data = content
        if (data == null) {
            CircularProgressIndicator()
            return
        }
        val task = data.task
        val due = task?.dueAt
        val ref = if (reference.due == 0L && due != null) reference.copy(due = due, expectedDue = due) else reference
        if (task == null || !ref.matches(task)) {
            Text("Задача выполнена, удалена или перенесена.")
            return
        }
        val checklist = if (ref.due == ref.expectedDue) data.items else emptyList()
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val read = remember(task, checklist) {
            buildList {
                add(task.title)
                if (task.notes.isNotBlank()) add(task.notes)
                checklist.filterNot { it.isDone }.forEach { add(it.text) }
            }.joinToString(". ")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(task.title, style = MaterialTheme.typography.headlineSmall)
                Text("Срок: ${formatDateTime(ref.due)}", style = MaterialTheme.typography.bodyMedium)
                ListenButton(text = read, autoPlay = intent.action == ReminderContract.ACTION_LISTEN)
            }
            item {
                Text("Отложить", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (preset in listOf(SnoozePreset.FIFTEEN_MINUTES, SnoozePreset.ONE_HOUR, SnoozePreset.EVENING)) {
                        SnapOutlinedButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                if (coordinator.snooze(ref, preset)) finish() else failed = true
                                busy = false
                            }
                        }) { Text(preset.label) }
                    }
                }
                if (failed) Text("Не удалось отложить задачу.", color = MaterialTheme.colorScheme.error)
            }
            if (checklist.isNotEmpty()) {
                item {
                    val done = checklist.count { it.isDone }
                    Text("Выполнено $done из ${checklist.size}", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { done.toFloat() / checklist.size }, modifier = Modifier.fillMaxWidth())
                }
                items(checklist, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(value = item.isDone, enabled = !busy, role = Role.Checkbox) { checked ->
                                scope.launch { coordinator.check(ref, item.id, checked) }
                            }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked = item.isDone, onCheckedChange = null)
                        Text(item.text)
                    }
                }
            }
            item {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            coordinator.complete(ref)
                            finish()
                        }
                    },
                ) { Text("Выполнено") }
            }
        }
    }

    companion object {
        /**
         * MainActivity is exported. Only an immutable app-issued tile token may request
         * automatic reading of private tasks. A bare external intent is ignored.
         */
        fun openToday(activity: Activity, intent: Intent?): Boolean {
            if (intent?.action != ReminderContract.ACTION_SPEAK_TODAY) return false
            val token = runCatching {
                IntentCompat.getParcelableExtra(intent, TILE_TOKEN, PendingIntent::class.java)
            }.getOrNull()
            intent.removeExtra(TILE_TOKEN)
            intent.action = null
            if (token != null && token == todayToken(activity, create = false)) {
                token.cancel()
                activity.startActivity(Intent(activity, ReminderActionsActivity::class.java).apply {
                    action = ReminderContract.ACTION_SPEAK_TODAY
                })
            }
            return true
        }
    }
}
