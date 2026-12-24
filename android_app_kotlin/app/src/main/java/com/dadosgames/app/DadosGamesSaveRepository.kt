package com.dadosgames.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

class DadosGamesSaveRepository(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "dados_games_wal.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        try { db.execSQL("PRAGMA synchronous=NORMAL;") } catch (_: Exception) {}
        try { db.execSQL("PRAGMA cache_size=-4096;") } catch (_: Exception) {}
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS saves_wal (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                game_id TEXT NOT NULL,
                slot TEXT NOT NULL,
                seq INTEGER NOT NULL,
                stage_label TEXT NOT NULL DEFAULT '',
                payload_blob BLOB NOT NULL,
                size_bytes INTEGER NOT NULL,
                sha256 TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_saves_game_updated ON saves_wal(game_id, updated_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun saveBinaryFrame(gameId: String, slot: String, payload: ByteArray, stageLabel: String = ""): JSONObject {
        val now = System.currentTimeMillis()
        val sha = sha256Short(payload)
        val seq = nextSeq(gameId)
        val cv = ContentValues().apply {
            put("game_id", gameId)
            put("slot", slot)
            put("seq", seq)
            put("stage_label", stageLabel)
            put("payload_blob", payload)
            put("size_bytes", payload.size)
            put("sha256", sha)
            put("updated_at", now)
        }
        writableDatabase.insert("saves_wal", null, cv)
        return JSONObject()
            .put("ok", true)
            .put("gameId", gameId)
            .put("slot", slot)
            .put("seq", seq)
            .put("stage", stageLabel)
            .put("bytes", payload.size)
            .put("sha256", sha)
            .put("updatedAt", now)
    }

    @Synchronized
    fun saveStageJson(gameId: String, stageLabel: String, jsonText: String): JSONObject =
        saveBinaryFrame(gameId, "stage_state", jsonText.toByteArray(Charsets.UTF_8), stageLabel)

    @Synchronized
    fun listSaves(gameId: String? = null, limit: Int = 50): String {
        val arr = JSONArray()
        val sql = if (gameId.isNullOrBlank()) {
            "SELECT game_id, slot, seq, stage_label, size_bytes, sha256, updated_at FROM saves_wal ORDER BY updated_at DESC LIMIT ?"
        } else {
            "SELECT game_id, slot, seq, stage_label, size_bytes, sha256, updated_at FROM saves_wal WHERE game_id=? ORDER BY updated_at DESC LIMIT ?"
        }
        val args = if (gameId.isNullOrBlank()) arrayOf(limit.toString()) else arrayOf(gameId, limit.toString())
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                arr.put(
                    JSONObject()
                        .put("gameId", c.getString(0))
                        .put("slot", c.getString(1))
                        .put("seq", c.getInt(2))
                        .put("stage", c.getString(3))
                        .put("bytes", c.getInt(4))
                        .put("sha256", c.getString(5))
                        .put("updatedAt", c.getLong(6))
                )
            }
        }
        return JSONObject()
            .put("walMode", true)
            .put("count", arr.length())
            .put("saves", arr)
            .toString()
    }

    private fun nextSeq(gameId: String): Int {
        readableDatabase.rawQuery("SELECT COALESCE(MAX(seq), 0) + 1 FROM saves_wal WHERE game_id=?", arrayOf(gameId)).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 1
        }
    }

    private fun sha256Short(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
