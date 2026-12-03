package com.truthofmatthew.myna.sms

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.SubscriptionManager

data class Conversation(
    val thread: Long,
    val addresses: List<String>,
    val snippet: String,
    val date: Long,
    val unread: Int,
    val hasAttachment: Boolean,
    val error: Boolean,
)

data class Part(val uri: Uri, val type: String, val name: String?)

data class Message(
    val id: Long,
    val mms: Boolean,
    val thread: Long,
    val address: String,
    val body: String,
    val date: Long,
    /** Telephony box: 1 inbox, 2 sent, 3 draft, 4 outbox, 5 failed, 6 queued. */
    val box: Int,
    val read: Boolean,
    val sub: Int,
    val subject: String? = null,
    val parts: List<Part> = emptyList(),
    /** SMS delivery status: -1 none, 0 complete, 32 pending, 64 failed. */
    val status: Int = -1,
    /** An MMS that hasn't been downloaded yet (m-notification-ind). */
    val pending: Boolean = false,
) {
    val key get() = (if (mms) "m" else "s") + id
    val incoming get() = box == 1
}

data class Contact(val name: String, val number: String, val photo: Uri?)

data class Sim(val sub: Int, val name: String, val slot: Int, val number: String = "")

/** Reads and writes the phone's own SMS and MMS store, the one Samsung Messages uses too. */
object Phone {
    private val names = HashMap<String, Contact>()

    // RoleManager, not Telephony.Sms.getDefaultSmsPackage: on One UI the latter can return null while Myna holds the role.
    fun isDefault(context: Context) = context.getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_SMS)
    fun canRead(context: Context) = context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun conversations(context: Context): List<Conversation> {
        if (!canRead(context)) return emptyList()
        val r = context.contentResolver
        val canonical = HashMap<Long, String>()
        r.query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null, null, null)?.use { c ->
            while (c.moveToNext()) canonical[c.getLong(0)] = c.getString(1) ?: ""
        }
        val unread = HashMap<Long, Int>()
        r.query(Telephony.Sms.CONTENT_URI, arrayOf("thread_id"), "read = 0 AND type = 1", null, null)?.use { c ->
            while (c.moveToNext()) unread.merge(c.getLong(0), 1, Int::plus)
        }
        r.query(Telephony.Mms.CONTENT_URI, arrayOf("thread_id"), "read = 0 AND msg_box = 1", null, null)?.use { c ->
            while (c.moveToNext()) unread.merge(c.getLong(0), 1, Int::plus)
        }
        val out = ArrayList<Conversation>()
        val uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        r.query(uri, arrayOf("_id", "date", "message_count", "recipient_ids", "snippet", "error", "has_attachment"), null, null, "date DESC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(2) == 0) continue
                val addresses = c.getString(3).orEmpty().split(' ').mapNotNull { it.toLongOrNull()?.let(canonical::get) }.filter { it.isNotEmpty() }
                if (addresses.isEmpty()) continue
                out += Conversation(c.getLong(0), addresses, c.getString(4).orEmpty(), c.getLong(1), unread[c.getLong(0)] ?: 0, c.getInt(6) == 1, c.getInt(5) != 0)
            }
        }
        return out
    }

    fun messages(context: Context, thread: Long): List<Message> {
        if (!canRead(context)) return emptyList()
        return (sms(context, "thread_id = ?", arrayOf(thread.toString())) + mms(context, "thread_id = ?", arrayOf(thread.toString())))
            .sortedBy { it.date }
    }

    fun sms(context: Context, where: String?, args: Array<String>?, limit: Int = 0): List<Message> {
        val out = ArrayList<Message>()
        val sort = "date DESC" + if (limit > 0) " LIMIT $limit" else ""
        context.contentResolver.query(Telephony.Sms.CONTENT_URI,
            arrayOf("_id", "thread_id", "address", "body", "date", "type", "read", "sub_id", "status"), where, args, sort)?.use { c ->
            while (c.moveToNext()) out += Message(c.getLong(0), false, c.getLong(1), c.getString(2).orEmpty(), c.getString(3).orEmpty(),
                c.getLong(4), c.getInt(5), c.getInt(6) == 1, c.getInt(7), status = c.getInt(8))
        }
        return out
    }

    fun mms(context: Context, where: String?, args: Array<String>?, limit: Int = 0): List<Message> {
        val r = context.contentResolver
        val out = ArrayList<Message>()
        val sort = "date DESC" + if (limit > 0) " LIMIT $limit" else ""
        r.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "msg_box", "read", "sub_id", "sub", "m_type"), where, args, sort)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val parts = ArrayList<Part>()
                val text = StringBuilder()
                r.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "name", "cl"), "mid = ?", arrayOf(id.toString()), null)?.use { p ->
                    while (p.moveToNext()) {
                        val type = p.getString(1).orEmpty()
                        when {
                            type == "application/smil" -> {}
                            type == "text/plain" -> p.getString(2)?.let { if (text.isNotEmpty()) text.append('\n'); text.append(it) }
                            else -> parts += Part(Uri.parse("content://mms/part/${p.getLong(0)}"), type, p.getString(3) ?: p.getString(4))
                        }
                    }
                }
                val box = c.getInt(3)
                out += Message(id, true, c.getLong(1), mmsAddress(context, id, box == 1), text.toString(), c.getLong(2) * 1000, box,
                    c.getInt(4) == 1, c.getInt(5), c.getString(6)?.let(::decodeSubject), parts, pending = c.getInt(7) == 130)
            }
        }
        return out
    }

    /** The sender of an incoming MMS, or the recipients of a sent one. */
    private fun mmsAddress(context: Context, id: Long, incoming: Boolean): String {
        val found = ArrayList<String>()
        context.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), "type = ?",
            arrayOf(if (incoming) "137" else "151"), null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let { found += it } }
        return found.joinToString(",")
    }

    // Samsung stores some subjects as ISO-8859-1 bytes of UTF-8 text.
    private fun decodeSubject(s: String) = runCatching { String(s.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8) }.getOrDefault(s)
        .takeIf { !it.contains('�') } ?: s

    fun search(context: Context, query: String): List<Message> {
        if (query.isBlank() || !canRead(context)) return emptyList()
        val like = "%${query.replace("%", "")}%"
        val sms = sms(context, "body LIKE ?", arrayOf(like), 300)
        val mmsIds = ArrayList<String>()
        context.contentResolver.query(Uri.parse("content://mms/part"), arrayOf("mid"), "ct = 'text/plain' AND text LIKE ?", arrayOf(like), null)?.use { c ->
            while (c.moveToNext() && mmsIds.size < 100) mmsIds += c.getLong(0).toString()
        }
        val mms = if (mmsIds.isEmpty()) emptyList() else mms(context, "_id IN (${mmsIds.joinToString(",")})", null)
        return (sms + mms).sortedByDescending { it.date }
    }

    fun message(context: Context, key: String): Message? {
        val id = key.drop(1)
        return if (key.startsWith("m")) mms(context, "_id = ?", arrayOf(id)).firstOrNull() else sms(context, "_id = ?", arrayOf(id)).firstOrNull()
    }

    fun threadFor(context: Context, addresses: Collection<String>): Long = Telephony.Threads.getOrCreateThreadId(context, addresses.toSet())

    fun addressesOf(context: Context, thread: Long): List<String> =
        conversations(context).firstOrNull { it.thread == thread }?.addresses.orEmpty()

    // Writing needs the SMS role; without it the provider ignores us.

    fun markRead(context: Context, thread: Long) {
        if (!isDefault(context)) return
        val v = ContentValues().apply { put("read", 1); put("seen", 1) }
        context.contentResolver.update(Telephony.Sms.CONTENT_URI, v, "thread_id = ? AND read = 0", arrayOf(thread.toString()))
        context.contentResolver.update(Telephony.Mms.CONTENT_URI, v, "thread_id = ? AND read = 0", arrayOf(thread.toString()))
    }

    fun markUnread(context: Context, thread: Long) {
        if (!isDefault(context)) return
        val last = messages(context, thread).lastOrNull { it.incoming } ?: return
        val v = ContentValues().apply { put("read", 0) }
        context.contentResolver.update(uriOf(last), v, null, null)
    }

    fun deleteThread(context: Context, thread: Long) {
        if (!isDefault(context)) return
        if (Local.trashOn(context)) messages(context, thread).forEach { Trash.keep(context, it) }
        context.contentResolver.delete(ContentUris.withAppendedId(Telephony.Threads.CONTENT_URI, thread), null, null)
    }

    fun deleteMessage(context: Context, m: Message) {
        if (!isDefault(context)) return
        if (Local.trashOn(context)) Trash.keep(context, m)
        context.contentResolver.delete(uriOf(m), null, null)
    }

    fun uriOf(m: Message): Uri = ContentUris.withAppendedId(if (m.mms) Telephony.Mms.CONTENT_URI else Telephony.Sms.CONTENT_URI, m.id)

    /**
     * Contact for a number, from one bulk read of the address book keyed by the last 9 digits (enough to match
     * +98 912… with 0912…). A lookup per number is far too slow with a thousand conversations.
     */
    fun contact(context: Context, address: String): Contact? {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val index = synchronized(names) {
            if (!indexed) { allContacts(context).forEach { c -> key(c.number)?.let { names.putIfAbsent(it, c) } }; indexed = true }
            names
        }
        return key(address)?.let { index[it] }
    }

    private fun key(number: String): String? = number.filter(Char::isDigit).takeLast(9).takeIf { it.length >= 5 }

    private var indexed = false
    fun forgetNames() = synchronized(names) { names.clear(); indexed = false }

    fun name(context: Context, address: String) = contact(context, address)?.name ?: address

    fun title(context: Context, addresses: List<String>) = addresses.joinToString(", ") { name(context, it) }

    fun allContacts(context: Context): List<Contact> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = ArrayList<Contact>()
        val seen = HashSet<String>()
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI),
            null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE LOCALIZED ASC")?.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1) ?: continue
                if (seen.add((c.getString(0) ?: "") + PhoneNumberUtils.normalizeNumber(number))) out += Contact(c.getString(0) ?: number, number, c.getString(2)?.let(Uri::parse))
            }
        }
        return out
    }

    fun sims(context: Context): List<Sim> {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            .map { info ->
                val number = runCatching { context.getSystemService(SubscriptionManager::class.java).getPhoneNumber(info.subscriptionId) }.getOrDefault("")
                Sim(info.subscriptionId, info.displayName?.toString() ?: "SIM ${info.simSlotIndex + 1}", info.simSlotIndex, number)
            }
    }

    fun same(a: String, b: String) = PhoneNumberUtils.areSamePhoneNumber(a, b, "") || a == b
}
