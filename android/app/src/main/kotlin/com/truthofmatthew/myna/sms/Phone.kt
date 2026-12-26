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

/** The SIM to answer from: the one that got the newest incoming message, else the last one used; -1 if none is known or still in the phone. */
fun replySub(messages: List<Message>, sims: List<Sim>): Int {
    fun usable(m: Message) = m.sub >= 0 && (sims.isEmpty() || sims.any { it.sub == m.sub })
    val newest = messages.filter(::usable).sortedByDescending { it.date }
    return (newest.firstOrNull { it.incoming } ?: newest.firstOrNull())?.sub ?: -1
}

/** Reads and writes the phone's own SMS and MMS store, the one Samsung Messages uses too. */
object Phone {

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

    /**
     * The newest [limit] messages of [thread], oldest first (0 for all). Chats load a page and ask for more as you
     * scroll up: a 5,000-message conversation took seconds to load whole.
     */
    fun messages(context: Context, thread: Long, limit: Int = 0, addresses: List<String> = emptyList()): List<Message> {
        if (!canRead(context)) return emptyList()
        val args = arrayOf(thread.toString())
        // In a one-to-one chat every MMS is from or to that one number, so its address needs no lookup.
        val known = addresses.singleOrNull()
        val all = sms(context, "thread_id = ?", args, limit) + mms(context, "thread_id = ?", args, limit, known)
        return all.sortedBy { it.date }.let { if (limit > 0) it.takeLast(limit) else it }
    }

    /** The unread incoming messages of [thread], oldest first, at most [limit]: what a notification shows. */
    fun unread(context: Context, thread: Long, limit: Int = 8): List<Message> {
        val args = arrayOf(thread.toString())
        return (sms(context, "thread_id = ? AND read = 0 AND type = 1", args, limit) + mms(context, "thread_id = ? AND read = 0 AND msg_box = 1", args, limit))
            .sortedBy { it.date }.takeLast(limit)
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

    /** MMS rows, with all their parts read in one query rather than one per message. [knownAddress] skips the address lookup. */
    fun mms(context: Context, where: String?, args: Array<String>?, limit: Int = 0, knownAddress: String? = null): List<Message> {
        val r = context.contentResolver
        val sort = "date DESC" + if (limit > 0) " LIMIT $limit" else ""
        class Row(val id: Long, val thread: Long, val date: Long, val box: Int, val read: Boolean, val sub: Int, val subject: String?, val pending: Boolean)
        val rows = ArrayList<Row>()
        r.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "msg_box", "read", "sub_id", "sub", "m_type"), where, args, sort)?.use { c ->
            while (c.moveToNext()) rows += Row(c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getInt(4) == 1, c.getInt(5), c.getString(6), c.getInt(7) == 130)
        }
        if (rows.isEmpty()) return emptyList()
        val parts = HashMap<Long, MutableList<Part>>()
        val texts = HashMap<Long, StringBuilder>()
        // SQLite allows at most 999 parameters; ids are numbers from the provider, so they go in the query directly.
        rows.chunked(500).forEach { chunk ->
            r.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "name", "cl", "mid"), "mid IN (${chunk.joinToString(",") { it.id.toString() }})", null, "seq")?.use { p ->
                while (p.moveToNext()) {
                    val mid = p.getLong(5)
                    val type = p.getString(1).orEmpty()
                    when {
                        type == "application/smil" -> {}
                        type == "text/plain" -> p.getString(2)?.let { val t = texts.getOrPut(mid) { StringBuilder() }; if (t.isNotEmpty()) t.append('\n'); t.append(it) }
                        else -> parts.getOrPut(mid) { ArrayList() } += Part(Uri.parse("content://mms/part/${p.getLong(0)}"), type, p.getString(3) ?: p.getString(4))
                    }
                }
            }
        }
        return rows.map { m ->
            Message(m.id, true, m.thread, knownAddress ?: mmsAddress(context, m.id, m.box == 1), texts[m.id]?.toString().orEmpty(), m.date * 1000, m.box,
                m.read, m.sub, m.subject?.let(::decodeSubject), parts[m.id].orEmpty(), pending = m.pending)
        }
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

    fun search(context: Context, query: String, limit: Int = 300): List<Message> {
        if (query.isBlank() || !canRead(context)) return emptyList()
        val (where, arg) = Words.sql("body", query)
        val sms = sms(context, where, arrayOf(arg), limit)
        val mmsIds = ArrayList<String>()
        context.contentResolver.query(Uri.parse("content://mms/part"), arrayOf("mid"), "ct = 'text/plain' AND " + Words.sql("text", query).first, arrayOf(arg), null)?.use { c ->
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

    /** The numbers in one conversation: one thread row and its addresses, not the whole list. */
    fun addressesOf(context: Context, thread: Long): List<String> {
        if (!canRead(context)) return emptyList()
        val uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        val ids = context.contentResolver.query(uri, arrayOf("recipient_ids"), "_id = ?", arrayOf(thread.toString()), null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.split(' ')?.mapNotNull { it.toLongOrNull() }.orEmpty()
        if (ids.isEmpty()) return emptyList()
        return buildList {
            context.contentResolver.query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"),
                "_id IN (${ids.joinToString(",")})", null, null)?.use { c -> while (c.moveToNext()) c.getString(1)?.takeIf { it.isNotEmpty() }?.let(::add) }
        }
    }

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
        if (m.id < 0) return Local.deleteBlocked(context, -m.id)
        context.contentResolver.delete(uriOf(m), null, null)
    }

    fun uriOf(m: Message): Uri = ContentUris.withAppendedId(if (m.mms) Telephony.Mms.CONTENT_URI else Telephony.Sms.CONTENT_URI, m.id)

    /** Texts Myna set aside, as messages. Their ids are negative, so they never clash with the inbox's. */
    fun blockedTexts(context: Context, query: String = ""): List<Message> =
        Local.blockedTexts(context).filter { query.isEmpty() || Words.has(it.body, query) }.map { Message(-it.id, false, -1, it.address, it.body, it.date, 1, true, -1) }

    /**
     * Contact for a number, from one bulk read of the address book keyed by the last 9 digits (enough to match
     * +98 912… with 0912…). A lookup per number is far too slow with a thousand conversations.
     */
    fun contact(context: Context, address: String): Contact? {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val names = index ?: synchronized(this) { index ?: readIndex(context).also { index = it; watchContacts(context.applicationContext) } }
        return key(address)?.let { names[it] }
    }

    @Volatile private var index: Map<String, Contact>? = null
    private fun readIndex(context: Context) = HashMap<String, Contact>().apply { allContacts(context).forEach { c -> key(c.number)?.let { putIfAbsent(it, c) } } }

    /** Reads the address book again in the background when it changes, so a new name shows up and no screen waits for it. */
    private fun watchContacts(app: Context) {
        if (watching) return
        watching = true
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val refresh = Runnable { Thread { runCatching { index = readIndex(app); Local.changed() } }.start() }
        app.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { handler.removeCallbacks(refresh); handler.postDelayed(refresh, 2000) }
        })
    }
    private var watching = false

    private fun key(number: String): String? = number.filter(Char::isDigit).takeLast(9).takeIf { it.length >= 5 }

    fun forgetNames() { index = null }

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

    /** [replySub] for the conversation with [addresses], for senders that don't show a SIM picker. */
    fun replySub(context: Context, addresses: List<String>): Int =
        if (addresses.isEmpty()) -1 else replySub(messages(context, threadFor(context, addresses), limit = 50, addresses), sims(context))

    fun same(a: String, b: String) = PhoneNumberUtils.areSamePhoneNumber(a, b, "") || a == b
}
