package com.snaptask.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.snaptask.app.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var coordinator: ReminderCoordinator
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        dispatch(scope) { coordinator.receive(intent) }
    }
}

internal fun BroadcastReceiver.dispatch(scope: CoroutineScope, work: suspend () -> Unit) {
    val pending = goAsync()
    scope.launch { work() }.invokeOnCompletion { pending.finish() }
}
