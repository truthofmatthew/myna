package com.truthofmatthew.myna.sms

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow

/** [rule] fills the category on its own (see [Kinds]); [hidden] keeps its chip off the list. */
data class Category(val id: Long, val name: String, val rule: String? = null, val hidden: Boolean = false)
data class Scheduled(val id: Long, val addresses: List<String>, val body: String, val at: Long, val sub: Int, val attachments: List<String>)
data class BlockedText(val id: Long, val address: String, val body: String, val date: Long)

/**
 * What Samsung Messages keeps for itself and the phone's SMS store has no room for: pins, stars, categories,
 * quick responses, scheduled texts, blocked phrases and the texts they caught. Settings live in [prefs].
 */
object Local {
    /** Bumped on every change here or in the phone's store, so screens reload. */
    val changes = MutableStateFlow(0)
    fun changed() { changes.value++ }

    private var helper: Helper? = null
    private fun db(context: Context): SQLiteDatabase =
        (helper ?: synchronized(this) { helper ?: Helper(context.applicationContext).also { helper = it } }).writableDatabase

    private class Helper(context: Context) : SQLiteOpenHelper(context, "myna.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE pinned (thread INTEGER PRIMARY KEY, pos INTEGER)")
            db.execSQL("CREATE TABLE starred (msg TEXT PRIMARY KEY, thread INTEGER, at INTEGER)")
            db.execSQL("CREATE TABLE category (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, pos INTEGER)")
            db.execSQL("CREATE TABLE thread_category (thread INTEGER, category INTEGER, PRIMARY KEY (thread, category))")
            db.execSQL("CREATE TABLE quick (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT, pos INTEGER)")
            db.execSQL("CREATE TABLE scheduled (id INTEGER PRIMARY KEY AUTOINCREMENT, addresses TEXT, body TEXT, at INTEGER, sub INTEGER, attachments TEXT)")
            db.execSQL("CREATE TABLE phrase (text TEXT PRIMARY KEY)")
            db.execSQL("CREATE TABLE blocked_text (id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT, body TEXT, date INTEGER)")
            db.execSQL("CREATE TABLE trash (id INTEGER PRIMARY KEY AUTOINCREMENT, json TEXT, deleted INTEGER)")
            db.execSQL("CREATE TABLE draft (thread INTEGER PRIMARY KEY, text TEXT)")
            upgrade(db, 1)
            listOf("Thanks!", "I'm in a meeting. I'll call you back.", "I'm on my way.", "Talk to you later.", "Can't talk now. Text me.")
                .forEachIndexed { i, t -> db.insert("quick", null, ContentValues().apply { put("text", t); put("pos", i) }) }
        }
        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = upgrade(db, old)

        // 2: categories get rules and belong to senders, not threads; Contacts, Banks and Other come first.
        private val context = context
        private fun upgrade(db: SQLiteDatabase, old: Int) {
            if (old < 2) {
                db.execSQL("ALTER TABLE category ADD COLUMN rule TEXT")
                db.execSQL("ALTER TABLE category ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE sender_category (sender TEXT PRIMARY KEY, category INTEGER)")
                listOf("Contacts" to Kinds.CONTACTS, "Banks" to Kinds.BANKS, "Other" to Kinds.OTHER).forEachIndexed { i, (name, rule) ->
                    db.insert("category", null, ContentValues().apply { put("name", name); put("rule", rule); put("pos", i - 3) })
                }
                db.rawQuery("SELECT thread, category FROM thread_category", null).use { c ->
                    while (c.moveToNext()) {
                        val addresses = runCatching { Phone.addressesOf(context, c.getLong(0)) }.getOrDefault(emptyList())
                        if (addresses.isNotEmpty()) db.insertWithOnConflict("sender_category", null,
                            ContentValues().apply { put("sender", Kinds.key(addresses)); put("category", c.getLong(1)) }, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }
        }
    }

    private fun longs(context: Context, sql: String, vararg args: String) = buildList {
        db(context).rawQuery(sql, args).use { c -> while (c.moveToNext()) add(c.getLong(0)) }
    }

    // Pins, in the order shown.
    fun pinned(context: Context): List<Long> = longs(context, "SELECT thread FROM pinned ORDER BY pos")
    fun pin(context: Context, threads: Collection<Long>, on: Boolean) {
        val db = db(context)
        threads.forEach { t ->
            if (on) db.insertWithOnConflict("pinned", null, ContentValues().apply { put("thread", t); put("pos", System.currentTimeMillis() / 1000) }, SQLiteDatabase.CONFLICT_IGNORE)
            else db.delete("pinned", "thread = ?", arrayOf(t.toString()))
        }
        changed()
    }
    fun reorderPinned(context: Context, order: List<Long>) {
        val db = db(context)
        order.forEachIndexed { i, t -> db.update("pinned", ContentValues().apply { put("pos", i) }, "thread = ?", arrayOf(t.toString())) }
        changed()
    }

    // Stars.
    fun starred(context: Context): Set<String> = buildSet { db(context).rawQuery("SELECT msg FROM starred", null).use { c -> while (c.moveToNext()) add(c.getString(0)) } }
    fun star(context: Context, m: Message, on: Boolean) {
        if (on) db(context).insertWithOnConflict("starred", null, ContentValues().apply { put("msg", m.key); put("thread", m.thread); put("at", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
        else db(context).delete("starred", "msg = ?", arrayOf(m.key))
        changed()
    }

    // Categories.
    fun categories(context: Context): List<Category> = buildList {
        db(context).rawQuery("SELECT id, name, rule, hidden FROM category ORDER BY pos, id", null).use { c ->
            while (c.moveToNext()) add(Category(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) == 1))
        }
    }
    fun addCategory(context: Context, name: String): Long =
        db(context).insert("category", null, ContentValues().apply { put("name", name.trim()); put("pos", System.currentTimeMillis() / 1000) }).also { changed() }
    fun renameCategory(context: Context, id: Long, name: String) { db(context).update("category", ContentValues().apply { put("name", name.trim()) }, "id = ?", arrayOf(id.toString())); changed() }
    fun hideCategory(context: Context, id: Long, hidden: Boolean) { db(context).update("category", ContentValues().apply { put("hidden", if (hidden) 1 else 0) }, "id = ?", arrayOf(id.toString())); changed() }

    /** Deletes a category and returns a way to bring it back, senders and all. */
    fun deleteCategory(context: Context, id: Long): () -> Unit {
        val db = db(context)
        val row = db.rawQuery("SELECT name, rule, hidden, pos FROM category WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) ContentValues().apply { put("id", id); put("name", c.getString(0)); put("rule", c.getString(1)); put("hidden", c.getInt(2)); put("pos", c.getLong(3)) } else null
        }
        val senders = senderCategories(context).filterValues { it == id }.keys
        db.delete("category", "id = ?", arrayOf(id.toString()))
        db.delete("sender_category", "category = ?", arrayOf(id.toString()))
        changed()
        return { if (row != null) { db.insert("category", null, row); assign(context, senders, id) } }
    }
    fun reorderCategories(context: Context, order: List<Long>) {
        order.forEachIndexed { i, id -> db(context).update("category", ContentValues().apply { put("pos", i) }, "id = ?", arrayOf(id.toString())) }
        changed()
    }

    /** Senders you filed by hand ([Kinds.key] → category). */
    fun senderCategories(context: Context): Map<String, Long> = buildMap {
        db(context).rawQuery("SELECT sender, category FROM sender_category", null).use { c -> while (c.moveToNext()) put(c.getString(0), c.getLong(1)) }
    }
    /** Files senders under a category; null hands them back to the rules. */
    fun assign(context: Context, senders: Collection<String>, category: Long?) {
        val db = db(context)
        senders.forEach { s ->
            if (category == null) db.delete("sender_category", "sender = ?", arrayOf(s))
            else db.insertWithOnConflict("sender_category", null, ContentValues().apply { put("sender", s); put("category", category) }, SQLiteDatabase.CONFLICT_REPLACE)
        }
        changed()
    }

    // Quick responses.
    fun quick(context: Context): List<Pair<Long, String>> = buildList {
        db(context).rawQuery("SELECT id, text FROM quick ORDER BY pos, id", null).use { c -> while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) }
    }
    fun saveQuick(context: Context, id: Long?, text: String) {
        val v = ContentValues().apply { put("text", text) }
        if (id == null) db(context).insert("quick", null, v.apply { put("pos", System.currentTimeMillis() / 1000) }) else db(context).update("quick", v, "id = ?", arrayOf(id.toString()))
        changed()
    }
    fun deleteQuick(context: Context, id: Long) { db(context).delete("quick", "id = ?", arrayOf(id.toString())); changed() }

    // Scheduled texts.
    fun scheduled(context: Context): List<Scheduled> = buildList {
        db(context).rawQuery("SELECT id, addresses, body, at, sub, attachments FROM scheduled ORDER BY at", null).use { c ->
            while (c.moveToNext()) add(Scheduled(c.getLong(0), c.getString(1).split('\n'), c.getString(2), c.getLong(3), c.getInt(4),
                c.getString(5).orEmpty().split('\n').filter { it.isNotEmpty() }))
        }
    }
    fun schedule(context: Context, s: Scheduled): Long {
        val v = ContentValues().apply {
            put("addresses", s.addresses.joinToString("\n")); put("body", s.body); put("at", s.at); put("sub", s.sub); put("attachments", s.attachments.joinToString("\n"))
        }
        val id = if (s.id > 0) s.id.also { db(context).update("scheduled", v, "id = ?", arrayOf(it.toString())) } else db(context).insert("scheduled", null, v)
        changed()
        return id
    }
    fun unschedule(context: Context, id: Long) { db(context).delete("scheduled", "id = ?", arrayOf(id.toString())); changed() }

    // Blocked phrases and the texts they caught.
    fun phrases(context: Context): List<String> = buildList { db(context).rawQuery("SELECT text FROM phrase ORDER BY text", null).use { c -> while (c.moveToNext()) add(c.getString(0)) } }
    fun addPhrase(context: Context, text: String) { db(context).insertWithOnConflict("phrase", null, ContentValues().apply { put("text", text.trim()) }, SQLiteDatabase.CONFLICT_IGNORE); changed() }
    fun deletePhrase(context: Context, text: String) { db(context).delete("phrase", "text = ?", arrayOf(text)); changed() }
    fun blockedTexts(context: Context): List<BlockedText> = buildList {
        db(context).rawQuery("SELECT id, address, body, date FROM blocked_text ORDER BY date DESC", null).use { c -> while (c.moveToNext()) add(BlockedText(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))) }
    }
    fun keepBlocked(context: Context, address: String, body: String, date: Long) {
        db(context).insert("blocked_text", null, ContentValues().apply { put("address", address); put("body", body); put("date", date) }); changed()
    }
    fun deleteBlocked(context: Context, id: Long) { db(context).delete("blocked_text", "id = ?", arrayOf(id.toString())); changed() }

    // Trash rows (see Trash).
    fun trashRows(context: Context): List<Pair<Long, String>> = buildList {
        db(context).rawQuery("SELECT id, json FROM trash ORDER BY deleted DESC", null).use { c -> while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) }
    }
    fun addTrash(context: Context, json: String) { db(context).insert("trash", null, ContentValues().apply { put("json", json); put("deleted", System.currentTimeMillis()) }) }
    fun removeTrash(context: Context, id: Long) { db(context).delete("trash", "id = ?", arrayOf(id.toString())); changed() }
    fun expiredTrash(context: Context): List<Pair<Long, String>> = buildList {
        db(context).rawQuery("SELECT id, json FROM trash WHERE deleted < ?", arrayOf((System.currentTimeMillis() - 30L * 24 * 3600 * 1000).toString())).use { c ->
            while (c.moveToNext()) add(c.getLong(0) to c.getString(1))
        }
    }

    // Drafts, per conversation.
    fun draft(context: Context, thread: Long): String =
        db(context).rawQuery("SELECT text FROM draft WHERE thread = ?", arrayOf(thread.toString())).use { if (it.moveToFirst()) it.getString(0) else "" }
    fun drafts(context: Context): Map<Long, String> = buildMap { db(context).rawQuery("SELECT thread, text FROM draft", null).use { c -> while (c.moveToNext()) put(c.getLong(0), c.getString(1)) } }
    fun saveDraft(context: Context, thread: Long, text: String) {
        if (text.isBlank()) db(context).delete("draft", "thread = ?", arrayOf(thread.toString()))
        else db(context).insertWithOnConflict("draft", null, ContentValues().apply { put("thread", thread); put("text", text) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // Settings.
    fun prefs(context: Context) = context.getSharedPreferences("messages", Context.MODE_PRIVATE)
    fun flag(context: Context, key: String, default: Boolean) = prefs(context).getBoolean(key, default)
    fun setFlag(context: Context, key: String, on: Boolean) { prefs(context).edit().putBoolean(key, on).apply(); changed() }

    fun trashOn(context: Context) = flag(context, TRASH, true)

    const val TRASH = "trash"
    const val DELIVERY_REPORTS = "delivery_reports"
    const val AUTO_DOWNLOAD = "mms_auto_download"
    const val AUTO_DOWNLOAD_ROAMING = "mms_auto_download_roaming"
    const val BLOCK_UNKNOWN = "block_unknown"
    const val PREVIEW = "notification_preview"
    const val DELETE_OLD = "delete_old"
    const val SHOW_SUBJECT = "always_subject"
    const val GROUP_MMS = "group_mms"
    const val SMS_ONLY = "sms_only"
    const val TEXT_COUNTER = "text_counter"
    const val SWIPE_REPLY = "swipe_reply"
}
