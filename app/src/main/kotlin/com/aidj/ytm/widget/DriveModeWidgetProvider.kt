package com.aidj.ytm.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.aidj.ytm.R
import com.aidj.ytm.playback.voice.DriveModeService

/**
 * Home-screen widget. Starting a microphone foreground service from a widget tap is one of the
 * few background-start exemptions Android allows, so this is the one-tap "get in the car" button.
 */
class DriveModeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_drive_mode).apply {
            setOnClickPendingIntent(
                R.id.widget_start_drive,
                serviceIntent(context, REQUEST_START, DriveModeService.startIntent(context, startMusic = true)),
            )
            setOnClickPendingIntent(
                R.id.widget_talk,
                serviceIntent(
                    context,
                    REQUEST_TALK,
                    Intent(context, DriveModeService::class.java).setAction(DriveModeService.ACTION_TALK),
                ),
            )
        }
        appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
    }

    private fun serviceIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(context, requestCode, intent, flags)
        } else {
            PendingIntent.getService(context, requestCode, intent, flags)
        }
    }

    private companion object {
        const val REQUEST_START = 10
        const val REQUEST_TALK = 11
    }
}
