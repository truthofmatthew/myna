package com.truthofmatthew.myna

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

const val SAMSUNG_MESSAGES = "com.samsung.android.messaging"

/** The pending changes from the Mac, applied by BatchActivity once Myna holds the SMS role. */
object Batch {
    fun save(context: Context, json: String) = context.getSharedPreferences("batch", Context.MODE_PRIVATE).edit().putString("json", json).apply()
    fun load(context: Context): String? = context.getSharedPreferences("batch", Context.MODE_PRIVATE).getString("json", null)
    fun clear(context: Context) = context.getSharedPreferences("batch", Context.MODE_PRIVATE).edit().remove("json").apply()

    /** True while Myna holds the SMS role only to apply a batch, and should hand it back to Samsung Messages after. */
    fun temporary(context: Context) = context.getSharedPreferences("batch", Context.MODE_PRIVATE).getBoolean("temporary", false) &&
        com.truthofmatthew.myna.sms.Phone.isDefault(context)
    fun setTemporary(context: Context, on: Boolean) = context.getSharedPreferences("batch", Context.MODE_PRIVATE).edit().putBoolean("temporary", on).apply()

    /** Asks the user on the phone to approve; the Mac can't switch the SMS app by itself. */
    fun notify(context: Context, summary: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("batch", "Changes from your Mac", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 2, Intent(context, BatchActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(2, Notification.Builder(context, "batch")
            .setSmallIcon(android.R.drawable.ic_menu_delete)
            .setContentTitle("Your Mac wants to $summary")
            .setContentText(if (com.truthofmatthew.myna.sms.Phone.isDefault(context)) "Tap to approve." else "Tap to approve. Myna becomes the SMS app for a moment, then hands it back.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }
}
