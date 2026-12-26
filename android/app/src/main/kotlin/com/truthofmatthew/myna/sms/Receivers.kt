package com.truthofmatthew.myna.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.provider.Telephony

// Android only offers the SMS role to an app with all of these: SMS and MMS delivery, a compose screen for
// sms:/smsto: links (MessagesActivity), and "respond via message" for the incoming-call screen.

/** Incoming texts, while Myna is the SMS app. Numbers on the phone's own block list never get here; Android drops them (see [Block]). */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val first = parts.firstOrNull() ?: return
        val address = first.displayOriginatingAddress ?: return
        val body = parts.joinToString("") { it.displayMessageBody ?: "" }
        val pending = goAsync()
        Thread {
            try {
                if (Block.isBlocked(context, address) || Block.phrase(context, body) || Block.unknown(context, address)) {
                    Local.keepBlocked(context, address, body, System.currentTimeMillis())
                    return@Thread
                }
                val row = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body)
                    put(Telephony.Sms.DATE, System.currentTimeMillis()); put(Telephony.Sms.DATE_SENT, first.timestampMillis)
                    put(Telephony.Sms.READ, 0); put(Telephony.Sms.SEEN, 0)
                    put(Telephony.Sms.SUBSCRIPTION_ID, intent.getIntExtra("subscription", -1))
                    first.serviceCenterAddress?.let { put(Telephony.Sms.SERVICE_CENTER, it) }
                    put(Telephony.Sms.PROTOCOL, first.protocolIdentifier)
                })
                val thread = row?.let { threadOf(context, it) } ?: return@Thread
                Notify.incoming(context, thread)
                Old.trim(context, thread)
                Local.changed()
            } finally { pending.finish() }
        }.start()
    }
}

class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread { try { Mms.pushed(context, intent) } finally { pending.finish() } }.start()
    }
}

/** "Respond via message" from the incoming-call screen. */
class RespondService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val to = intent?.data?.schemeSpecificPart?.substringBefore('?')
        val body = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (!to.isNullOrBlank() && !body.isNullOrBlank()) Send.message(this, to.split(',', ';'), body)
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

private fun threadOf(context: Context, row: Uri): Long? =
    context.contentResolver.query(row, arrayOf("thread_id"), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null }

/** Scheduled texts: one alarm per text, sent from [Fire]. */
object Schedule {
    fun arm(context: Context, id: Long, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = intent(context, id)
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun cancel(context: Context, id: Long) {
        context.getSystemService(AlarmManager::class.java).cancel(intent(context, id))
        Local.unschedule(context, id)
    }

    fun add(context: Context, s: Scheduled) = arm(context, Local.schedule(context, s), s.at)

    private fun intent(context: Context, id: Long) = PendingIntent.getBroadcast(context, id.toInt(),
        Intent(context, Fire::class.java).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    class Fire : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra("id", -1)
            val s = Local.scheduled(context).firstOrNull { it.id == id } ?: return
            Local.unschedule(context, id)
            Send.message(context, s.addresses, s.body, s.sub, s.attachments.map(Uri::parse))
        }
    }

    /** Alarms don't survive a restart. */
    class Boot : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = System.currentTimeMillis()
            Local.scheduled(context).forEach { arm(context, it.id, maxOf(it.at, now + 5_000)) }
            Trash.expire(context)
        }
    }
}

/** "Delete old messages": keeps each conversation under 1,000 texts and 100 picture messages, oldest go first. */
object Old {
    fun trim(context: Context, thread: Long) {
        if (!Local.flag(context, Local.DELETE_OLD, false) || !Phone.isDefault(context)) return
        val all = Phone.messages(context, thread)
        val starred = Local.starred(context)
        val sms = all.filter { !it.mms && it.key !in starred }
        val mms = all.filter { it.mms && it.key !in starred }
        (sms.dropLast(1000) + mms.dropLast(100)).forEach { context.contentResolver.delete(Phone.uriOf(it), null, null) }
    }
}
