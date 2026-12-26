package com.truthofmatthew.myna.sms

import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers
import android.provider.Telephony
import com.truthofmatthew.myna.Batch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The phone has one shared block list for calls and texts, but Android throws away texts from numbers on it before any
 * app sees them. So once Myna is both the SMS app and the call screening app, it keeps the numbers itself: calls are
 * still rejected ([CallScreen]) and texts are set aside without a notification. Otherwise the phone's list does the job.
 * Phrases and "unknown senders" are Myna's own filters.
 */
object Block {
    /** The phone's block list (readable only by the default SMS app) plus Myna's own. */
    fun numbers(context: Context): List<String> = (onPhone(context).values + local(context)).distinct()

    fun isBlocked(context: Context, number: String) =
        number in Listed(local(context)) || runCatching { BlockedNumberContract.isBlocked(context, number) }.getOrDefault(false)

    /** Whether Myna does the blocking itself, for texts and calls. Not while it's the SMS app only to apply a batch from the Mac. */
    fun handles(context: Context) = Phone.isDefault(context) && !Batch.temporary(context) &&
        context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_CALL_SCREENING)

    /**
     * Blocks calls and texts when Myna is the default SMS app. Otherwise Android won't let Myna touch the phone's list, so
     * the number goes on Myna's own: its conversation leaves Myna's list, and the full block happens once Myna
     * becomes the default. Returns true when calls and texts are both blocked now.
     */
    @Synchronized
    fun block(context: Context, number: String, on: Boolean): Boolean {
        val mineOnly = on && handles(context)
        val phoneWide = !mineOnly && Phone.isDefault(context) && runCatching {
            if (on) context.contentResolver.insert(BlockedNumbers.CONTENT_URI, row(number))
            else BlockedNumberContract.unblock(context, number)
        }.isSuccess
        val mine = local(context).filterNot { same(it, number) }.toMutableSet()
        if (on && !phoneWide) mine += number
        Local.prefs(context).edit().putStringSet(LOCAL, mine).apply()
        Local.changed()
        return mineOnly || phoneWide
    }

    /** Puts every blocked number where it now belongs: with Myna when it [handles] blocking, else on the phone's list. */
    @Synchronized
    fun sync(context: Context) {
        if (!handles(context)) return toPhone(context)
        val phone = onPhone(context)
        if (phone.isEmpty()) return
        // Saved to disk before anything leaves the phone's list, so no number can get lost in between.
        if (!Local.prefs(context).edit().putStringSet(LOCAL, local(context) + phone.values).commit()) return
        phone.keys.chunked(500).forEach { context.contentResolver.delete(BlockedNumbers.CONTENT_URI, "${BlockedNumbers.COLUMN_ID} IN (${it.joinToString(",")})", null) }
        Local.changed()
    }

    /** Moves Myna's blocks to the phone's list, which Samsung Messages uses. Only works while Myna is the default SMS app. */
    @Synchronized
    fun toPhone(context: Context) {
        val mine = local(context)
        if (mine.isEmpty() || !Phone.isDefault(context)) return
        val there = onPhone(context).values.toSet()
        runCatching { context.contentResolver.bulkInsert(BlockedNumbers.CONTENT_URI, (mine - there).map(::row).toTypedArray()) }
        val now = onPhone(context).values.toSet()
        Local.prefs(context).edit().putStringSet(LOCAL, mine - now).commit()
        Local.changed()
    }

    private fun row(number: String) = ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) }

    private fun onPhone(context: Context): Map<Long, String> = runCatching {
        buildMap {
            context.contentResolver.query(BlockedNumbers.CONTENT_URI, arrayOf(BlockedNumbers.COLUMN_ID, BlockedNumbers.COLUMN_ORIGINAL_NUMBER), null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(1)?.let { put(c.getLong(0), it) }
            }
        }
    }.getOrDefault(emptyMap())

    private fun local(context: Context): Set<String> = Local.prefs(context).getStringSet(LOCAL, emptySet()).orEmpty()

    /** Groups a sender's texts whatever the number's format. A name like "Bank 1" stays a name. */
    fun key(n: String) = if (n.any(Char::isLetter)) n.trim().lowercase() else n.filter(Char::isDigit).takeLast(9).ifEmpty { n }

    /** The same number with or without its country code (0912…, +98 912…). The last digits alone don't do: +98 1000 1234567 isn't +98 2000 1234567. */
    fun same(a: String, b: String): Boolean {
        val x = a.filter(Char::isDigit).trimStart('0'); val y = b.filter(Char::isDigit).trimStart('0')
        if (x.isEmpty() || y.isEmpty() || (a + b).any(Char::isLetter)) return a.trim().equals(b.trim(), ignoreCase = true)
        val (short, long) = if (x.length < y.length) x to y else y to x
        return short == long || short.length >= 7 && long.length - short.length <= 3 && long.endsWith(short)
    }

    /** [numbers], quick to look up in. */
    class Listed(numbers: Collection<String>) {
        private val byEnd = numbers.groupBy(::end)
        operator fun contains(number: String) = byEnd[end(number)].orEmpty().any { same(it, number) }
        private fun end(n: String) = if (n.any(Char::isLetter)) n.trim().lowercase() else n.filter(Char::isDigit).trimStart('0').takeLast(7).ifEmpty { n.trim() }
    }
    private const val LOCAL = "blocked_local"

    /** Whether [query] finds this blocked number: by number however it's written (0912…, +98 912…, ۰۹۱۲…), by name, or by words in its newest text. */
    fun matches(query: String, number: String, name: String, snippet: String?): Boolean {
        val q = fold(query.trim())
        if (q.isEmpty() || listOfNotNull(number, name, snippet).any { fold(it).contains(q, ignoreCase = true) }) return true
        if (q.any(Char::isLetter)) return false
        val digits = q.filter(Char::isDigit)
        val n = fold(number).filter(Char::isDigit)
        // A leading 0 or 00 stands in for the country code, which is one to three digits.
        val national = digits.trimStart('0')
        return digits.isNotEmpty() && (n.contains(digits) || digits.length >= 9 && key(n) == key(digits) ||
            digits.startsWith('0') && national.isNotEmpty() && n.indexOf(national) in 0..3)
    }

    /** Persian and Arabic digits as 0-9, and Arabic ي and ك as the Persian letters, so either keyboard finds the text. */
    private fun fold(s: String) = String(CharArray(s.length) { i ->
        val c = s[i]
        when { c.isDigit() -> '0' + Character.digit(c, 10); c == 'ي' || c == 'ى' -> 'ی'; c == 'ك' -> 'ک'; else -> c }
    })

    fun phrase(context: Context, body: String): Boolean = Local.phrases(context).any { body.contains(it, ignoreCase = true) }

    /** With "Block unknown senders" on, texts from numbers not in contacts are set aside. Short codes count as unknown too. */
    fun unknown(context: Context, address: String) = Local.flag(context, Local.BLOCK_UNKNOWN, false) && Phone.contact(context, address) == null
}

/** Deleted messages, kept 30 days when the Trash setting is on. Attachments are copied to app storage. */
object Trash {
    data class Item(val row: Long, val address: String, val body: String, val date: Long, val mms: Boolean, val box: Int, val sub: Int, val files: List<Pair<String, String>>,
                    val read: Boolean = true)

    private fun dir(context: Context) = File(context.filesDir, "trash").apply { mkdirs() }

    fun keep(context: Context, m: Message) {
        val files = JSONArray()
        m.parts.forEach { p ->
            val f = File(dir(context), "${System.nanoTime()}-${p.name ?: "part"}".replace('/', '_'))
            runCatching { context.contentResolver.openInputStream(p.uri)?.use { i -> f.outputStream().use { i.copyTo(it) } } }
            files.put(JSONObject().put("type", p.type).put("path", f.name))
        }
        Local.addTrash(context, JSONObject().put("address", m.address).put("body", m.body).put("date", m.date).put("mms", m.mms)
            .put("box", m.box).put("sub", m.sub).put("read", m.read).put("subject", m.subject).put("files", files).toString())
    }

    fun items(context: Context): List<Item> = Local.trashRows(context).map { (row, json) ->
        val o = JSONObject(json)
        val files = o.optJSONArray("files") ?: JSONArray()
        Item(row, o.optString("address"), o.optString("body"), o.optLong("date"), o.optBoolean("mms"), o.optInt("box", 1), o.optInt("sub", -1),
            (0 until files.length()).map { files.getJSONObject(it).let { f -> f.getString("type") to File(dir(context), f.getString("path")).path } }, o.optBoolean("read", true))
    }

    fun restore(context: Context, item: Item) {
        if (!Phone.isDefault(context)) return
        if (item.mms || item.files.isNotEmpty()) {
            val parts = item.files.mapNotNull { (type, path) -> File(path).takeIf { it.exists() }?.let { Pdu.Attachment(type, it.name.substringAfter('-'), it.readBytes()) } } +
                listOfNotNull(item.body.takeIf { it.isNotEmpty() }?.let { Pdu.Attachment("text/plain", "text_0.txt", it.toByteArray()) })
            val addresses = item.address.split(',')
            Mms.persist(context, if (item.box == 1) 1 else 2, if (item.box == 1) addresses.first() else null, if (item.box == 1) emptyList() else addresses,
                null, parts, item.date, true, item.sub)
        } else {
            context.contentResolver.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
                put("address", item.address); put("body", item.body); put("date", item.date); put("type", item.box); put("read", if (item.read) 1 else 0); put("seen", 1); put("sub_id", item.sub)
            })
        }
        forget(context, item)
    }

    /** Runs [delete] and returns an undo that puts back exactly what it moved to Trash. Call off the main thread. */
    fun undoable(context: Context, delete: () -> Unit): () -> Unit {
        val before = Local.trashRows(context).map { it.first }.toSet()
        delete()
        val added = items(context).filter { it.row !in before }
        return { added.forEach { restore(context, it) }; Local.changed() }
    }

    fun forget(context: Context, item: Item) {
        item.files.forEach { File(it.second).delete() }
        Local.removeTrash(context, item.row)
    }

    fun empty(context: Context) = items(context).forEach { forget(context, it) }

    fun expire(context: Context) = Local.expiredTrash(context).map { it.first }.toSet().let { old -> if (old.isNotEmpty()) items(context).filter { it.row in old }.forEach { forget(context, it) } }
}
