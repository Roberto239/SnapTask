package com.snaptask.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.data.ShareDraft
import com.snaptask.app.data.ShareDraftStore
import com.snaptask.app.notifications.ReminderActionsActivity
import com.snaptask.app.notifications.ReminderContract
import com.snaptask.app.ui.AppViewModel
import com.snaptask.app.ui.navigation.SnapTaskRoot
import com.snaptask.app.ui.screens.taskeditor.EDITOR_ACTION_PHOTO
import com.snaptask.app.ui.screens.taskeditor.EDITOR_ACTION_VOICE
import com.snaptask.app.ui.theme.SnapTaskTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow

private data class EditorLaunchRequest(val action: String, val token: Int)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var shareDraftStore: ShareDraftStore

    private val pendingTaskId = MutableStateFlow<Long?>(null)
    private val openSharedToken = MutableStateFlow(0)
    private val pendingEditorLaunch = MutableStateFlow<EditorLaunchRequest?>(null)
    private var editorLaunchCounter = 0

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            if (!handleShortcutIntent(intent) && !handleShareIntent(intent)) {
                pendingTaskId.value = intent.taskIdExtra()
            }
        }

        setContent {
            val appViewModel: AppViewModel = hiltViewModel()
            val themeMode by appViewModel.themeMode.collectAsStateWithLifecycle()
            val openTaskId by pendingTaskId.collectAsStateWithLifecycle()
            val sharedToken by openSharedToken.collectAsStateWithLifecycle()
            val editorLaunch by pendingEditorLaunch.collectAsStateWithLifecycle()

            SnapTaskTheme(themeMode = themeMode) {
                SnapTaskRoot(
                    taskEdits = appViewModel.taskEdits,
                    openTaskId = openTaskId,
                    onTaskOpened = {
                        pendingTaskId.value = null
                        intent.removeExtra(ReminderContract.EXTRA_TASK_ID)
                    },
                    openSharedToken = sharedToken,
                    onSharedOpened = {
                        if (intent.action == Intent.ACTION_SEND) {
                            intent.action = null
                        }
                    },
                    openNewTaskAction = editorLaunch?.action,
                    openNewTaskToken = editorLaunch?.token ?: 0,
                    onNewTaskActionOpened = {
                        pendingEditorLaunch.value = null
                        if (intent.action == ACTION_NEW_VOICE || intent.action == ACTION_NEW_PHOTO) {
                            intent.action = null
                        }
                    },
                )
            }
        }

        requestNotificationPermissionIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handleShortcutIntent(intent) && !handleShareIntent(intent)) {
            intent.taskIdExtra()?.let { pendingTaskId.value = it }
        }
    }

    private fun handleShortcutIntent(intent: Intent?): Boolean {
        if (ReminderActionsActivity.openToday(this, intent)) return true
        val action = when (intent?.action) {
            ACTION_NEW_VOICE -> EDITOR_ACTION_VOICE
            ACTION_NEW_PHOTO -> EDITOR_ACTION_PHOTO
            else -> return false
        }
        editorLaunchCounter += 1
        pendingEditorLaunch.value = EditorLaunchRequest(action, editorLaunchCounter)
        return true
    }

    private fun handleShareIntent(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return false
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.take(120)
        val item = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val body = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: item?.text)?.toString()?.trim()?.take(12_000)
        val text = listOfNotNull(subject?.takeUnless { body?.startsWith(it) == true }, body)
            .filter { it.isNotBlank() }.joinToString("\n")
        val extraStream = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val stream = (extraStream ?: item?.uri)?.takeIf {
            it.scheme == "content" && intent.type?.startsWith("image/") == true && it.authority != "$packageName.share"
        }
        if (text.isNullOrBlank() && stream == null) return false

        shareDraftStore.publish(ShareDraft(text = text, imageUri = stream?.toString()))
        openSharedToken.value += 1
        return true
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun Intent?.taskIdExtra(): Long? =
        this?.getLongExtra(ReminderContract.EXTRA_TASK_ID, 0L)?.takeIf { it != 0L }

    companion object {
        const val ACTION_NEW_VOICE = "com.snaptask.app.action.NEW_VOICE"
        const val ACTION_NEW_PHOTO = "com.snaptask.app.action.NEW_PHOTO"
    }
}
