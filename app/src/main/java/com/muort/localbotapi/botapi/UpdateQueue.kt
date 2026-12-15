package com.muort.localbotapi.botapi

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/**
 * Durable per-bot update queue.
 *
 * The cloud Bot API owns this queue internally; here it lives in SQLite so that a
 * process restart (or an app update) does not silently drop messages that were already
 * received from TDLib but not yet fetched by the bot framework.
 *
 * `update_id` is the row id: monotonically increasing, never reused. Rows are inserted
 * by [BotApiInbox] on the TDLib receive side and consumed by `getUpdates` / webhooks.
 */
class UpdateQueue private constructor(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    data class Row(val id: Long, val payload: JSONObject)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE updates (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                bot TEXT NOT NULL,
                payload TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_updates_bot_id ON updates(bot, id)")
        db.execSQL(
            """
            CREATE TABLE state (
                bot TEXT PRIMARY KEY NOT NULL,
                confirmed INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun append(bot: String, payload: JSONObject): Long {
        val values = ContentValues().apply {
            put("bot", bot)
            put("payload", payload.toString())
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("updates", null, values)
    }

    @Synchronized
    fun confirmed(bot: String): Long {
        readableDatabase.query(
            "state", arrayOf("confirmed"), "bot = ?", arrayOf(bot), null, null, null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    /** Confirms every update with an id lower than or equal to [id]. */
    @Synchronized
    fun confirm(bot: String, id: Long) {
        if (id <= 0L) return
        val db = writableDatabase
        val current = confirmed(bot)
        if (current >= id) return
        db.execSQL(
            "INSERT OR REPLACE INTO state(bot, confirmed) VALUES(?, ?)",
            arrayOf(bot, id)
        )
    }

    @Synchronized
    fun peek(bot: String, afterId: Long, limit: Int): List<Row> {
        val rows = ArrayList<Row>(limit)
        readableDatabase.query(
            "updates",
            arrayOf("id", "payload"),
            "bot = ? AND id > ?",
            arrayOf(bot, afterId.toString()),
            null,
            null,
            "id ASC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val payload = runCatching { JSONObject(cursor.getString(1)) }.getOrNull()
                    ?: continue
                rows.add(Row(id, payload))
            }
        }
        return rows
    }

    @Synchronized
    fun pendingCount(bot: String): Int {
        val boundary = confirmed(bot)
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM updates WHERE bot = ? AND id > ?",
            arrayOf(bot, boundary.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    /** Drops everything still pending; used by `drop_pending_updates`. */
    @Synchronized
    fun dropPending(bot: String) {
        val boundary = latest(bot)
        writableDatabase.delete("updates", "bot = ?", arrayOf(bot))
        confirm(bot, boundary)
    }

    @Synchronized
    fun latest(bot: String): Long {
        readableDatabase.rawQuery(
            "SELECT MAX(id) FROM updates WHERE bot = ?", arrayOf(bot)
        ).use { cursor ->
            return if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
        }
    }

    /** Keeps the table bounded; confirmed rows are only used for offset bookkeeping. */
    @Synchronized
    fun prune(bot: String, keep: Int = 1000) {
        val boundary = confirmed(bot) - keep
        if (boundary <= 0L) return
        writableDatabase.delete("updates", "bot = ? AND id <= ?", arrayOf(bot, boundary.toString()))
    }

    companion object {
        private const val DATABASE_NAME = "botapi-updates.db"
        private const val DATABASE_VERSION = 1

        @Volatile
        private var instance: UpdateQueue? = null

        fun get(context: Context): UpdateQueue =
            instance ?: synchronized(this) {
                instance ?: UpdateQueue(context).also { instance = it }
            }
    }
}