package com.truthofmatthew.myna

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.HandlerThread
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

/**
 * Text messages for the Mac: reads the phone's SMS store, watches it for new messages, and sends texts.
 * Samsung Messages (the default SMS app) writes every text to that store, received or sent.
 */
class Texts(private val context: Context, private val send: (JSONObject) -> Unit) {
    private val resolver = context.contentResolver
    private val thread = HandlerThread("myna-texts").apply { start() }
    private val handler = Handler(thread.looper)
    private var lastId = 0L

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = pushNew()
    }

    private val allowed get() = context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun start() = handler.post {
        if (!allowed) return@post
        lastId = query("1=1", emptyArray(), 1).firstOrNull()?.getLong("id") ?: 0L
        resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
    }

    fun stop() {
        handler.post {
            runCatching { resolver.unregisterContentObserver(observer) }
            thread.quitSafely()
        }
    }

    fun handle(message: JSONObject) = handler.post {
        if (!allowed) return@post send(JSONObject().put("t", "sms.error").put("error", "Allow Myna to read and send SMS on the phone."))
        when (message.optString("t")) {
            "sms.sync" -> sync(message.optInt("limit"), message.optLong("since"))
            "sms.send" -> sendText(message.optString("to"), message.optString("body"), message.optString("ref"))
            "sms.read" -> {
                // As the SMS app Myna marks them itself; otherwise it presses Samsung's own "Mark as read" button,
                // and failing that the Mac adds them to a batch.
                val ids = message.optJSONArray("ids")
                val done = if (com.truthofmatthew.myna.sms.Phone.isDefault(context) && ids != null) {
                    val v = android.content.ContentValues().apply { put("read", 1); put("seen", 1) }
                    for (i in 0 until ids.length()) resolver.update(android.content.ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, ids.getLong(i)), v, null, null)
                    true
                } else Notifications.active?.markRead(message.optString("address"), message.optString("name").ifEmpty { null }) == true
                send(JSONObject().put("t", "sms.read.done").put("ids", message.optJSONArray("ids")).put("ok", done))
            }
            "sms.batch" -> {
                Batch.save(context, message.toString())
                Batch.notify(context, BatchActivity.summary(message))
            }
        }
    }

    private fun pushNew() {
        val fresh = query("_id > ?", arrayOf(lastId.toString()), 200)
        if (fresh.isEmpty()) return
        lastId = fresh.maxOf { it.getLong("id") }
        send(JSONObject().put("t", "sms.new").put("messages", JSONArray(fresh)))
    }

    private fun sendText(to: String, body: String, ref: String) {
        if (to.isBlank() || body.isEmpty() || context.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return send(JSONObject().put("t", "sms.sent").put("ref", ref).put("ok", false))
        }
        // Through Myna's sender, which also stores the text when Myna is the SMS app.
        com.truthofmatthew.myna.sms.Send.sms(context, to, body, com.truthofmatthew.myna.sms.Phone.replySub(context, listOf(to))) { ok -> send(JSONObject().put("t", "sms.sent").put("ref", ref).put("ok", ok)) }
    }

    /**
     * The newest [limit] texts (0 for all of them), newest first, in pages: the first replaces the Mac's list so it
     * fills fast, the rest add to it. Each page carries the total for the Mac's progress bar; the last says done.
     * With [since], a reconnecting Mac already has the texts up to that id: it gets the state of what it has, then
     * only the newer texts (SMS ids only grow).
     */
    private fun sync(limit: Int, since: Long) {
        if (since > 0) sendState(limit, since)
        var page = ArrayList<JSONObject>()
        var sent = 0
        var total = 0
        fun flush(done: Boolean) {
            send(JSONObject().put("t", if (sent == 0 && since == 0L) "sms.list" else "sms.more").put("messages", JSONArray(page))
                .put("total", total).put("done", done))
            sent += page.size
            page = ArrayList()
        }
        walk("_id > ?", arrayOf(since.toString()), { total = if (limit > 0) minOf(limit, it) else it }) {
            page += it
            val last = sent + page.size == total
            if (page.size == PAGE || last) flush(last)
            !last
        }
        if (sent == 0 || page.isNotEmpty()) flush(true)
    }

    /** Which of the newest [limit] texts still exist, which are unread and what their senders are called now, so the Mac can catch up. */
    private fun sendState(limit: Int, since: Long) {
        val ids = JSONArray()
        val unread = JSONArray()
        val senders = HashSet<String>()
        var fresh = 0
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id", "type", "read", "address"), null, null, "date DESC")?.use { c ->
            while (c.moveToNext() && (limit == 0 || ids.length() < limit)) {
                val id = c.getLong(0)
                ids.put(id)
                if (c.getInt(1) == 1 && c.getInt(2) == 0) unread.put(id)
                if (id > since) fresh++
                c.getString(3)?.let(senders::add)
            }
        }
        val names = JSONObject()
        senders.forEach { a -> name(a)?.let { names.put(a, it) } }
        send(JSONObject().put("t", "sms.state").put("ids", ids).put("unread", unread).put("names", names).put("new", fresh))
    }

    /** Newest first. */
    private fun query(selection: String, args: Array<String>, limit: Int): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        walk(selection, args) { out += it; out.size < limit }
        return out
    }

    /** Tells [count] how many rows matched, then hands each text to [each], newest first, until it returns false. */
    private fun walk(selection: String, args: Array<String>, count: (Int) -> Unit = {}, each: (JSONObject) -> Boolean) {
        val columns = arrayOf("_id", "thread_id", "address", "body", "date", "type", "read")
        resolver.query(Telephony.Sms.CONTENT_URI, columns, selection, args, "date DESC")?.use { c ->
            count(c.count)
            while (c.moveToNext()) {
                val address = c.getString(2) ?: continue
                val text = JSONObject()
                    .put("id", c.getLong(0)).put("thread", c.getLong(1)).put("address", address)
                    .put("body", c.getString(3) ?: "").put("date", c.getLong(4)).put("type", c.getInt(5))
                    .put("read", c.getInt(6) == 1)
                    .apply { name(address)?.let { put("name", it) } }
                if (!each(text)) break
            }
        }
    }

    // From the index: a lookup per sender took 4 seconds for a thousand of them.
    private fun name(address: String): String? = com.truthofmatthew.myna.sms.Phone.contact(context, address)?.name

    companion object {
        // About 1 MB of JSON at most, well under the 4 MB frame limit.
        private const val PAGE = 1000
    }
}
