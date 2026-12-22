package com.truthofmatthew.myna.sms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.Settings
import com.truthofmatthew.myna.R
import com.truthofmatthew.myna.ui.MessagesActivity

/** Message notifications, with Reply and Mark as read, like Samsung Messages' own. */
object Notify {
    const val CHANNEL = "messages"
    private const val FAILED = "failed"

    fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH).apply { setShowBadge(true) })
        nm.createNotificationChannel(NotificationChannel(FAILED, "Messages that didn't send", NotificationManager.IMPORTANCE_HIGH))
    }

    fun open(context: Context, thread: Long): PendingIntent = PendingIntent.getActivity(context, thread.toInt(),
        Intent(context, MessagesActivity::class.java).putExtra("thread", thread).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Shows (or refreshes) the notification for [thread] with its unread messages. */
    fun incoming(context: Context, thread: Long) {
        if (MessagesActivity.visibleThread == thread) return
        channels(context)
        val unread = Phone.unread(context, thread)
        val nm = context.getSystemService(NotificationManager::class.java)
        if (unread.isEmpty()) { nm.cancel(thread.toInt()); return }
        val addresses = Phone.addressesOf(context, thread).ifEmpty { listOf(unread.last().address) }
        val preview = Local.flag(context, Local.PREVIEW, true)
        val me = Person.Builder().setName("You").build()
        val style = Notification.MessagingStyle(me).setConversationTitle(if (addresses.size > 1) Phone.title(context, addresses) else null)
            .setGroupConversation(addresses.size > 1)
        unread.forEach { m ->
            val c = Phone.contact(context, m.address)
            val person = Person.Builder().setName(c?.name ?: m.address).setKey(m.address).apply { c?.photo?.let { setIcon(Icon.createWithContentUri(it)) } }.build()
            val text = if (!preview) "New message" else m.body.ifEmpty { if (m.pending) "Picture message" else if (m.parts.isNotEmpty()) "Attachment" else "" }
            style.addMessage(Notification.MessagingStyle.Message(text, m.date, person).apply {
                if (preview) m.parts.firstOrNull { it.type.startsWith("image/") }?.let { setData(it.type, it.uri) }
            })
        }
        val reply = Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_send), "Reply",
            PendingIntent.getBroadcast(context, thread.toInt(), Intent(context, Actions::class.java).setAction(REPLY).putExtra("thread", thread),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Message").build())
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(true).build()
        val read = Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_view), "Mark as read",
            PendingIntent.getBroadcast(context, thread.toInt(), Intent(context, Actions::class.java).setAction(READ).putExtra("thread", thread),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ).build()
        nm.notify(thread.toInt(), Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(open(context, thread))
            .setSubText(Phone.sims(context).takeIf { it.size > 1 }?.firstOrNull { it.sub == unread.last().sub }?.name)
            .setNumber(unread.size)
            .setWhen(unread.last().date)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .addAction(read).addAction(reply)
            .apply {
                // Samsung-style "Copy code" for verification texts.
                Codes.find(unread.last().body)?.let { code ->
                    addAction(Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_edit), "Copy $code",
                        PendingIntent.getBroadcast(context, thread.toInt(), Intent(context, Codes.Copy::class.java).putExtra("code", code),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
                }
            }
            .build())
    }

    fun cancel(context: Context, thread: Long) = context.getSystemService(NotificationManager::class.java).cancel(thread.toInt())

    fun failed(context: Context, row: Uri?) {
        channels(context)
        val thread = row?.let { context.contentResolver.query(it, arrayOf("thread_id"), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null } } ?: return
        context.getSystemService(NotificationManager::class.java).notify(-thread.toInt() - 1, Notification.Builder(context, FAILED)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle("Message not sent")
            .setContentText("To ${Phone.title(context, Phone.addressesOf(context, thread))}. Tap to try again.")
            .setContentIntent(open(context, thread))
            .setAutoCancel(true)
            .build())
    }

    /** Opens the per-channel sound and vibration settings, which Android owns. */
    fun soundSettings(context: Context) = context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private const val REPLY = "com.truthofmatthew.myna.REPLY"
    private const val READ = "com.truthofmatthew.myna.READ"
    private const val KEY_REPLY = "reply"

    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val thread = intent.getLongExtra("thread", -1).takeIf { it >= 0 } ?: return
            val pending = goAsync()
            Thread {
                try {
                    when (intent.action) {
                        REPLY -> {
                            val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
                            if (!text.isNullOrBlank()) {
                                val addresses = Phone.addressesOf(context, thread)
                                Send.message(context, addresses, text, Phone.replySub(context, addresses))
                            }
                            Phone.markRead(context, thread)
                            cancel(context, thread)
                        }
                        READ -> { Phone.markRead(context, thread); cancel(context, thread) }
                    }
                    Local.changed()
                } finally { pending.finish() }
            }.start()
        }
    }
}
