package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

/**
 * Native Android home screen widget providing quick one-tap access to
 * Apex Connect pairing/devices, file transfer, and remote controls.
 */
class ApexConnectWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (widgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_apex_connect)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                createTabPendingIntent(context, "dashboard", 100)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_devices,
                createTabPendingIntent(context, "devices", 101)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_transfer,
                createTabPendingIntent(context, "transfers", 102)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_remote,
                createTabPendingIntent(context, "remote", 103)
            )
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    private fun createTabPendingIntent(context: Context, tab: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_START_TAB, tab)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
