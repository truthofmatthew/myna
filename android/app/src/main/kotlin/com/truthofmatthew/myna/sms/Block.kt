package com.truthofmatthew.myna.sms

import android.content.ContentValues
import android.content.Context
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Blocked numbers live in the phone's shared block list (calls and texts, same list Samsung uses). Only the default
 * SMS or phone app may read or change it. Phrases and "unknown senders" are Myna's own filters.
 */
object Block {
    /** The phone's block list (readable only by the default SMS app) plus Myna's own. */
    fun numbers(context: Context): List<String> = (runCatching {
        buildList {
            context.contentResolver.query(BlockedNumbers.CONTENT_URI, arrayOf(BlockedNumbers.COLUMN_ORIGINAL_NUMBER), null, null, null)?.use { c ->
                while (c.moveToNext()) add(c.getString(0))
            }
        }
    }.getOrDefault(emptyList()) + local(context)).distinctBy { key(it) }

    fun isBlocked(context: Context, number: String) =
        local(context).any { key(it) == key(number) } || runCatching { BlockedNumberContract.isBlocked(context, number) }.getOrDefault(false)

    /**
     * Blocks phone-wide when Myna is the default SMS app. Otherwise Android won't let Myna touch the phone's list, so
     * the number goes on Myna's own: its conversation leaves Myna's list, and the phone-wide block happens once Myna
     * becomes the default. Returns true when the phone itself now blocks the number.
     */
    fun block(context: Context, number: String, on: Boolean): Boolean {
        val phoneWide = Phone.isDefault(context) && runCatching {
            if (on) context.contentResolver.insert(BlockedNumbers.CONTENT_URI, ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) })
            else BlockedNumberContract.unblock(context, number)
        }.isSuccess
        val mine = local(context).filterNot { key(it) == key(number) }.toMutableSet()
        if (on && !phoneWide) mine += number
        Local.prefs(context).edit().putStringSet(LOCAL, mine).apply()
        Local.changed()
        return phoneWide
    }

    /** Moves Myna's own blocks to the phone's list, once Myna is the default SMS app. */
    fun syncToPhone(context: Context) {
        if (!Phone.isDefault(context)) return
        local(context).forEach { block(context, it, true) }
    }

    private fun local(context: Context): Set<String> = Local.prefs(context).getStringSet(LOCAL, emptySet()).orEmpty()
    private fun key(n: String) = n.filter(Char::isDigit).takeLast(9).ifEmpty { n }
    private const val LOCAL = "blocked_local"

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
