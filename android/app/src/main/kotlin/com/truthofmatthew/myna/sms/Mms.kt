package com.truthofmatthew.myna.sms

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.BlockedNumberContract
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log

/** Picture and group messages in the phone's store: writing them, and fetching the ones the carrier announces. */
object Mms {
    /** Writes an MMS into [box] (1 inbox, 2 sent, 4 outbox); returns its row. */
    fun persist(context: Context, box: Int, from: String?, to: List<String>, subject: String?, parts: List<Pdu.Attachment>, date: Long,
                read: Boolean, sub: Int, mType: Int = if (box == 1) Pdu.RETRIEVE_CONF else Pdu.SEND_REQ, cc: List<String> = emptyList()): Uri? {
        val r = context.contentResolver
        val others = (listOfNotNull(from) + to + cc).filter { it.isNotBlank() && !mine(context, it) }.distinct()
        val thread = Phone.threadFor(context, others.ifEmpty { listOfNotNull(from).ifEmpty { to } })
        // One UI's provider rejects inserts into content://mms itself; each box has its own address.
        val boxUri = when (box) { 1 -> Telephony.Mms.Inbox.CONTENT_URI; 2 -> Telephony.Mms.Sent.CONTENT_URI; else -> Telephony.Mms.Outbox.CONTENT_URI }
        val row = r.insert(boxUri, ContentValues().apply {
            put("thread_id", thread); put("date", date / 1000); put("date_sent", date / 1000); put("msg_box", box)
            put("read", if (read) 1 else 0); put("seen", if (read) 1 else 0); put("sub_id", sub)
            put("ct", "application/vnd.wap.multipart.related"); put("m_type", mType); put("v", 18)
            put("m_size", parts.sumOf { it.data.size }); put("text_only", if (parts.all { it.type.startsWith("text/") }) 1 else 0)
            if (!subject.isNullOrBlank()) { put("sub", subject); put("sub_cs", 106) }
        }) ?: return null
        val id = row.lastPathSegment
        parts.forEachIndexed { i, p ->
            val v = ContentValues().apply {
                put("mid", id); put("seq", i); put("ct", p.type); put("name", p.name); put("cl", p.name); put("cid", "<${p.name}>")
                if (p.type.startsWith("text/")) { put("chset", 106); put("text", String(p.data, Pdu.charsetOf(p.charset))) }
            }
            val part = r.insert(Uri.parse("content://mms/$id/part"), v) ?: return@forEachIndexed
            if (!p.type.startsWith("text/")) r.openOutputStream(part)?.use { it.write(p.data) }
        }
        fun addr(a: String, type: Int) = r.insert(Uri.parse("content://mms/$id/addr"), ContentValues().apply { put("address", a); put("type", type); put("charset", 106) })
        addr(from ?: "insert-address-token", 137)
        to.forEach { addr(it, 151) }
        cc.forEach { addr(it, 130) }
        return row
    }

    /** A WAP push from the carrier: an MMS is waiting to be fetched. */
    fun pushed(context: Context, intent: Intent) {
        val data = intent.getByteArrayExtra("data") ?: return
        val sub = intent.getIntExtra("subscription", SubscriptionManager.getDefaultSmsSubscriptionId())
        val n = runCatching { Pdu.parse(data) }.getOrNull() ?: return
        if (n.type == Pdu.DELIVERY_IND) return
        if (n.type != Pdu.NOTIFICATION_IND || n.contentLocation == null) return
        val from = n.from ?: ""
        if (from.isNotEmpty() && runCatching { BlockedNumberContract.isBlocked(context, from) }.getOrDefault(false)) return
        if (Block.unknown(context, from)) { Local.keepBlocked(context, from, "MMS", System.currentTimeMillis()); return }
        val r = context.contentResolver
        // Duplicate pushes happen; the transaction id tells.
        r.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "tr_id = ?", arrayOf(n.transactionId ?: ""), null)?.use { if (it.count > 0) return }
        val thread = Phone.threadFor(context, listOf(from))
        val row = r.insert(Telephony.Mms.Inbox.CONTENT_URI, ContentValues().apply {
            put("thread_id", thread); put("date", System.currentTimeMillis() / 1000); put("msg_box", 1); put("read", 0); put("seen", 0)
            put("m_type", Pdu.NOTIFICATION_IND); put("ct_l", n.contentLocation); put("tr_id", n.transactionId); put("exp", n.expiry)
            put("m_size", n.size); put("sub_id", sub); put("v", 18); n.subject?.let { put("sub", it) }
        }) ?: return
        r.insert(Uri.parse("content://mms/${row.lastPathSegment}/addr"), ContentValues().apply { put("address", from); put("type", 137); put("charset", 106) })
        Local.changed()
        if (autoDownload(context)) Send.download(context, row, n.contentLocation, n.transactionId ?: "", sub)
        else Notify.incoming(context, thread)
    }

    /** Download a notified MMS on demand (the "Download" button in a chat). */
    fun download(context: Context, m: Message) {
        context.contentResolver.query(Phone.uriOf(m), arrayOf("ct_l", "tr_id"), null, null, null)?.use { c ->
            if (c.moveToFirst()) Send.download(context, Phone.uriOf(m), c.getString(0) ?: return, c.getString(1) ?: "", m.sub)
        }
    }

    /** The fetched message: replaces its notification row with the real thing. */
    fun received(context: Context, notification: Uri?, conf: Pdu.Parsed, sub: Int) {
        val from = conf.from ?: ""
        val text = conf.parts.filter { it.type == "text/plain" }.joinToString("\n") { String(it.data, Pdu.charsetOf(it.charset)) }
        if (Block.phrase(context, text)) {
            notification?.let { context.contentResolver.delete(it, null, null) }
            Local.keepBlocked(context, from, text.ifEmpty { "MMS" }, System.currentTimeMillis())
            return
        }
        val parts = conf.parts.filter { it.type != "application/smil" }
        val row = persist(context, 1, from, conf.to, conf.subject, parts, if (conf.date > 0) conf.date * 1000 else System.currentTimeMillis(), false, sub, cc = conf.cc)
        notification?.let { context.contentResolver.delete(it, null, null) }
        val thread = row?.let { context.contentResolver.query(it, arrayOf("thread_id"), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null } }
        if (thread != null) Notify.incoming(context, thread)
        Local.changed()
    }

    fun acknowledge(context: Context, transactionId: String, sub: Int) {
        val file = MmsFiles.file(context, "ack-${System.nanoTime()}.pdu").apply { writeBytes(Pdu.notifyResp(transactionId, true)) }
        runCatching { Send.manager(context, sub).sendMultimediaMessage(context, MmsFiles.uri(context, file), null, null, null as PendingIntent?) }
            .onFailure { Log.w("MynaMms", "notifyresp failed", it) }
    }

    private fun autoDownload(context: Context): Boolean {
        val roaming = context.getSystemService(TelephonyManager::class.java)?.isNetworkRoaming == true
        return if (roaming) Local.flag(context, Local.AUTO_DOWNLOAD_ROAMING, false) else Local.flag(context, Local.AUTO_DOWNLOAD, true)
    }

    private var numbers: List<String>? = null
    /** Whether [address] is one of this phone's own numbers; group MMS lists us among the recipients. */
    private fun mine(context: Context, address: String): Boolean {
        val own = numbers ?: runCatching {
            val sm = context.getSystemService(SubscriptionManager::class.java)
            sm.activeSubscriptionInfoList.orEmpty().map { sm.getPhoneNumber(it.subscriptionId) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList()).also { numbers = it }
        return own.any { Phone.same(it, address) }
    }
}
