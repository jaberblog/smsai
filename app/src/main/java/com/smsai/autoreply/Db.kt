package com.smsai.autoreply

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ContactRow(val key: String, val display: String)

data class InboxRow(
    val id: Long,
    val address: String,
    val body: String,
    val subId: Int,
    val receivedAt: Long,
    val attempts: Int
)

class Db private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "smsai.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE contacts(" +
                "key TEXT PRIMARY KEY, display TEXT NOT NULL, added_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE messages(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, phone TEXT NOT NULL, " +
                "role TEXT NOT NULL, content TEXT NOT NULL, ts INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX idx_messages_phone ON messages(phone, id)")
        db.execSQL(
            "CREATE TABLE inbox(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT NOT NULL, body TEXT NOT NULL, " +
                "sub_id INTEGER NOT NULL, received_at INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE logs(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, text TEXT NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    // ---------- contacts ----------
    @Synchronized
    fun isContact(key: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM contacts WHERE key=?", arrayOf(key)).use { it.moveToFirst() }

    @Synchronized
    fun addContact(key: String, display: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("display", display)
            put("added_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("contacts", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun removeContact(key: String) {
        writableDatabase.delete("contacts", "key=?", arrayOf(key))
        writableDatabase.delete("messages", "phone=?", arrayOf(key))
    }

    @Synchronized
    fun listContacts(): List<ContactRow> {
        val out = ArrayList<ContactRow>()
        readableDatabase.rawQuery("SELECT key, display FROM contacts ORDER BY added_at DESC", null).use { c ->
            while (c.moveToNext()) out.add(ContactRow(c.getString(0), c.getString(1)))
        }
        return out
    }

    // ---------- chat memory ----------
    @Synchronized
    fun addMessage(key: String, role: String, content: String, keep: Int) {
        val d = writableDatabase
        d.execSQL(
            "INSERT INTO messages(phone, role, content, ts) VALUES(?,?,?,?)",
            arrayOf<Any?>(key, role, content, System.currentTimeMillis())
        )
        val k = if (keep < 2) 2 else keep
        d.execSQL(
            "DELETE FROM messages WHERE phone=? AND id NOT IN " +
                "(SELECT id FROM messages WHERE phone=? ORDER BY id DESC LIMIT $k)",
            arrayOf<Any?>(key, key)
        )
    }

    /** Oldest -> newest */
    @Synchronized
    fun getHistory(key: String, limit: Int): List<Pair<String, String>> {
        val n = if (limit < 1) 1 else limit
        val list = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery(
            "SELECT role, content FROM messages WHERE phone=? ORDER BY id DESC LIMIT $n",
            arrayOf(key)
        ).use { c ->
            while (c.moveToNext()) list.add(c.getString(0) to c.getString(1))
        }
        list.reverse()
        return list
    }

    @Synchronized
    fun clearHistory(key: String) {
        writableDatabase.delete("messages", "phone=?", arrayOf(key))
    }

    // ---------- inbox queue (persisted until answered) ----------
    @Synchronized
    fun insertInbox(address: String, body: String, subId: Int): Long {
        val cv = ContentValues().apply {
            put("address", address)
            put("body", body)
            put("sub_id", subId)
            put("received_at", System.currentTimeMillis())
            put("attempts", 0)
        }
        return writableDatabase.insert("inbox", null, cv)
    }

    @Synchronized
    fun nextInbox(): InboxRow? {
        readableDatabase.rawQuery(
            "SELECT id, address, body, sub_id, received_at, attempts FROM inbox ORDER BY id ASC LIMIT 1",
            null
        ).use { c ->
            if (!c.moveToFirst()) return null
            return InboxRow(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4), c.getInt(5))
        }
    }

    @Synchronized
    fun setAttempts(id: Long, attempts: Int) {
        val cv = ContentValues().apply { put("attempts", attempts) }
        writableDatabase.update("inbox", cv, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    fun deleteInbox(id: Long) {
        writableDatabase.delete("inbox", "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    fun hasPending(): Boolean = nextInbox() != null

    // ---------- logs ----------
    @Synchronized
    fun log(text: String) {
        val d = writableDatabase
        val cv = ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("text", text)
        }
        d.insert("logs", null, cv)
        d.execSQL("DELETE FROM logs WHERE id <= (SELECT MAX(id) FROM logs) - 200")
    }

    @Synchronized
    fun recentLogs(n: Int): List<String> {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT ts, text FROM logs ORDER BY id DESC LIMIT $n", null).use { c ->
            while (c.moveToNext()) out.add(fmt.format(Date(c.getLong(0))) + "  " + c.getString(1))
        }
        return out
    }

    @Synchronized
    fun clearLogs() {
        writableDatabase.delete("logs", null, null)
    }

    companion object {
        @Volatile
        private var instance: Db? = null

        fun get(ctx: Context): Db =
            instance ?: synchronized(this) {
                instance ?: Db(ctx.applicationContext).also { instance = it }
            }

        /** Same number in different formats (0912.., +98912.., 98912..) -> same key. */
        fun normalize(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return if (digits.length >= 10) digits.takeLast(10) else raw.trim().lowercase()
        }
    }
}
