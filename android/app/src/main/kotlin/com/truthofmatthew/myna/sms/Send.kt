package com.truthofmatthew.myna.sms

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Sends texts and picture messages, and keeps the phone's store up to date while Myna is the SMS app. */
object Send {
    private val requests = AtomicInteger((System.currentTimeMillis() % 100000).toInt())
    private const val SENT = "com.truthofmatthew.myna.SENT"
    private const val DELIVERED = "com.truthofmatthew.myna.DELIVERED"
    private const val MMS_SENT = "com.truthofmatthew.myna.MMS_SENT"
    private const val MMS_DOWNLOADED = "com.truthofmatthew.myna.MMS_DOWNLOADED"

    fun manager(context: Context, sub: Int): SmsManager {
        val base = context.getSystemService(SmsManager::class.java)
        return if (sub >= 0 && sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) base.createForSubscriptionId(sub) else base
    }

    /** Sends [body] (and [attachments], content URIs) to [addresses]; picks SMS or MMS like Samsung Messages does. */
    fun message(context: Context, addresses: List<String>, body: String, sub: Int = -1, attachments: List<Uri> = emptyList(), subject: String? = null,
                onSent: ((Boolean) -> Unit)? = null) {
        // "SMS only": never MMS. Long texts go as a multipart SMS, groups as one text each, a subject joins the body.
        if (Local.flag(context, Local.SMS_ONLY, false)) {
            val text = listOfNotNull(subject?.takeIf { it.isNotBlank() }, body.takeIf { it.isNotEmpty() }).joinToString("\n")
            if (text.isNotEmpty()) addresses.forEach { sms(context, it, text, sub, onSent) }
        } else {
            val group = addresses.size > 1 && Local.flag(context, Local.GROUP_MMS, true)
            if (attachments.isNotEmpty() || !subject.isNullOrBlank() || group) mms(context, addresses, body, sub, attachments, subject)
            else addresses.forEach { sms(context, it, body, sub, onSent) }
        }
        Local.changed()
    }

    fun sms(context: Context, to: String, body: String, sub: Int = -1, onSent: ((Boolean) -> Unit)? = null) {
        val sms = manager(context, sub)
        val parts = sms.divideMessage(body)
        val reports = Local.flag(context, Local.DELIVERY_REPORTS, false)
        // Only the default SMS app has to write its own sent texts; for any other app the system does it.
        val row = if (Phone.isDefault(context)) context.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, ContentValues().apply {
            put("address", to); put("body", body); put("date", System.currentTimeMillis()); put("read", 1); put("seen", 1)
            put("type", 4); put("sub_id", sub); put("thread_id", Phone.threadFor(context, listOf(to))); put("status", if (reports) 32 else -1)
        }) else null
        val id = requests.getAndIncrement()
        onSent?.let { callbacks[id] = it }
        val sent = PendingIntent.getBroadcast(context, id, Intent(SENT).setClass(context, Status::class.java).setData(row).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val delivered = if (reports && row != null) PendingIntent.getBroadcast(context, id, Intent(DELIVERED).setClass(context, Status::class.java).setData(row),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) else null
        // Only the last part reports back; the text counts as sent once all of it went out.
        val sentList = ArrayList<PendingIntent?>(parts.map { null }).apply { set(size - 1, sent) }
        val deliveredList = ArrayList<PendingIntent?>(parts.map { null }).apply { set(size - 1, delivered) }
        runCatching { sms.sendMultipartTextMessage(to, null, parts, sentList, deliveredList) }.onFailure {
            Log.w("MynaSend", "SMS failed", it)
            row?.let { r -> context.contentResolver.update(r, ContentValues().apply { put("type", 5) }, null, null) }
            callbacks.remove(id)?.invoke(false)
        }
    }

    private val callbacks = java.util.concurrent.ConcurrentHashMap<Int, (Boolean) -> Unit>()

    fun mms(context: Context, addresses: List<String>, body: String, sub: Int, attachments: List<Uri>, subject: String?) {
        Thread {
            val limit = runCatching { manager(context, sub).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE) }.getOrDefault(0).takeIf { it > 0 } ?: 600_000
            val parts = ArrayList<Pdu.Attachment>()
            attachments.forEachIndexed { i, uri -> attachment(context, uri, i, limit / maxOf(1, attachments.size))?.let(parts::add) }
            if (body.isNotEmpty()) parts += Pdu.Attachment("text/plain", "text_0.txt", body.toByteArray())
            if (parts.isEmpty()) return@Thread
            val row = if (Phone.isDefault(context)) Mms.persist(context, 4, null, addresses, subject, parts, System.currentTimeMillis(), true, sub) else null
            val pdu = Pdu.sendReq(addresses, subject, parts, Local.flag(context, Local.DELIVERY_REPORTS, false))
            val file = MmsFiles.file(context, "send-${System.nanoTime()}.pdu").apply { writeBytes(pdu) }
            val sent = PendingIntent.getBroadcast(context, requests.getAndIncrement(),
                Intent(MMS_SENT).setClass(context, Status::class.java).setData(row).putExtra("file", file.name), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            runCatching { manager(context, sub).sendMultimediaMessage(context, MmsFiles.uri(context, file), null, null, sent) }.onFailure {
                Log.w("MynaSend", "MMS failed", it)
                row?.let { r -> context.contentResolver.update(r, ContentValues().apply { put("msg_box", 5) }, null, null) }
            }
            Local.changed()
        }.start()
    }

    /** Reads an attachment, shrinking photos until the message fits what the carrier accepts. */
    private fun attachment(context: Context, uri: Uri, i: Int, budget: Int): Pdu.Attachment? = runCatching {
        val r = context.contentResolver
        val type = r.getType(uri) ?: "application/octet-stream"
        val name = r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_") ?: "file_$i"
        var data = r.openInputStream(uri)!!.use { it.readBytes() }
        if (type.startsWith("image/") && type != "image/gif" && data.size > budget) {
            var bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(r, uri)) { d, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > 1600) d.setTargetSampleSize(longest / 1600)
            }
            var quality = 85
            while (true) {
                data = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
                if (data.size <= budget || (quality <= 30 && bitmap.width < 400)) break
                if (quality > 40) quality -= 15 else bitmap = Bitmap.createScaledBitmap(bitmap, bitmap.width * 3 / 4, bitmap.height * 3 / 4, true)
            }
            return@runCatching Pdu.Attachment("image/jpeg", name.substringBeforeLast('.') + ".jpg", data)
        }
        Pdu.Attachment(type, name, data)
    }.getOrNull()

    fun download(context: Context, notification: Uri, location: String, transactionId: String, sub: Int) {
        val file = MmsFiles.file(context, "dl-${System.nanoTime()}.pdu")
        val done = PendingIntent.getBroadcast(context, requests.getAndIncrement(),
            Intent(MMS_DOWNLOADED).setClass(context, Status::class.java).setData(notification)
                .putExtra("file", file.name).putExtra("tid", transactionId).putExtra("sub", sub),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { manager(context, sub).downloadMultimediaMessage(context, location, MmsFiles.uri(context, file), null, done) }
            .onFailure { Log.w("MynaSend", "MMS download failed", it) }
    }

    /** Sent, delivered and downloaded reports from the radio. */
    class Status : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val row = intent.data
            val ok = resultCode == Activity.RESULT_OK
            val pending = goAsync()
            Thread {
                try {
                    when (intent.action) {
                        SENT -> {
                            row?.let { context.contentResolver.update(it, ContentValues().apply { put("type", if (ok) 2 else 5); if (!ok) put("error_code", resultCode) }, null, null) }
                            callbacks.remove(intent.getIntExtra("id", -1))?.invoke(ok)
                            if (!ok) Notify.failed(context, row)
                        }
                        DELIVERED -> {
                            val pdu = intent.getByteArrayExtra("pdu")
                            val status = pdu?.let { SmsMessage.createFromPdu(it, intent.getStringExtra("format"))?.status } ?: 0
                            val value = when { status >= 64 -> 64; status >= 32 -> 32; else -> 0 }
                            row?.let { context.contentResolver.update(it, ContentValues().apply { put("status", value) }, null, null) }
                        }
                        MMS_SENT -> {
                            intent.getStringExtra("file")?.let { MmsFiles.file(context, it).delete() }
                            row?.let { context.contentResolver.update(it, ContentValues().apply { put("msg_box", if (ok) 2 else 5) }, null, null) }
                            if (!ok) Notify.failed(context, row)
                        }
                        MMS_DOWNLOADED -> {
                            val file = MmsFiles.file(context, intent.getStringExtra("file") ?: return@Thread)
                            val sub = intent.getIntExtra("sub", -1)
                            if (ok && file.length() > 0) {
                                val conf = Pdu.parse(file.readBytes())
                                Mms.received(context, row, conf, sub)
                                intent.getStringExtra("tid")?.let { tid -> Mms.acknowledge(context, tid, sub) }
                            } else {
                                Log.w("MynaSend", "MMS download result $resultCode")
                                row?.let { context.contentResolver.update(it, ContentValues().apply { put("st", 135) }, null, null) } // failed, can retry
                            }
                            file.delete()
                        }
                    }
                    Local.changed()
                } finally { pending.finish() }
            }.start()
        }
    }
}

/** Hands MMS PDU files to the phone's MMS service, which reads and writes them through this provider. */
class MmsFiles : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = file(context!!, uri.lastPathSegment ?: throw SecurityException())
        if (file.parentFile != dir(context!!)) throw SecurityException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri) = "application/vnd.wap.mms-message"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        private fun dir(context: Context) = File(context.cacheDir, "mms").apply { mkdirs() }
        fun file(context: Context, name: String) = File(dir(context), File(name).name)
        fun uri(context: Context, file: File): Uri = Uri.parse("content://${context.packageName}.mms/${file.name}")
    }
}
