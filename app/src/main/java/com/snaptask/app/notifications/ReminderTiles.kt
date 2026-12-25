package com.snaptask.app.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.Toast
import com.snaptask.app.MainActivity

internal const val TILE_TOKEN = "com.snaptask.app.extra.TODAY_TILE"

internal fun todayToken(context: Context, create: Boolean): PendingIntent? = PendingIntent.getActivity(
    context, 0,
    Intent(context, ReminderActionsActivity::class.java).setAction(ReminderContract.ACTION_SPEAK_TODAY),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or
        (if (create) PendingIntent.FLAG_CANCEL_CURRENT else PendingIntent.FLAG_NO_CREATE),
)

class PhotoTileService : SnapTaskTile(MainActivity.ACTION_NEW_PHOTO)
class VoiceTileService : SnapTaskTile(MainActivity.ACTION_NEW_VOICE)
class TodayTileService : SnapTaskTile(ReminderContract.ACTION_SPEAK_TODAY)

abstract class SnapTaskTile(private val tileAction: String) : TileService() {
    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { launch() } else launch()
    }

    @Suppress("DEPRECATION")
    private fun launch() {
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                action = tileAction
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (tileAction == ReminderContract.ACTION_SPEAK_TODAY) {
                    putExtra(TILE_TOKEN, todayToken(this@SnapTaskTile, create = true))
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            } else {
                startActivityAndCollapse(intent)
            }
        } catch (_: RuntimeException) {
            Toast.makeText(this, "Не удалось открыть SnapTask", Toast.LENGTH_SHORT).show()
        }
    }
}
