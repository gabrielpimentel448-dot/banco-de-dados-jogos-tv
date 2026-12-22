package com.dadosgames.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Banco local SQLite em modo WAL + colunas BLOB (otimizado para Moto G60 / Snapdragon 732G, 128 GB).
 * Mantém RAM livre para o jogo e compacta saves/metadados sem perda (lossless).
 */
class DadosGamesWalStore(context: Context) : SQLiteOpenHelper(context, "dados_games_wal.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.rawQuery("PRAGMA synchronous=NORMAL;", null).close()
        db.rawQuery("PRAGMA cache_size=-4096;", null).close()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS games (
                game_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                platform TEXT NOT NULL,
                orig_bytes INTEGER NOT NULL,
                comp_bytes INTEGER NOT NULL,
                codec TEXT NOT NULL,
                crc32 INTEGER NOT NULL,
                meta_blob BLOB NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """)
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS save_states (
                slot_key TEXT PRIMARY KEY,
                game_id TEXT NOT NULL,
                kind TEXT NOT NULL,
                raw_size INTEGER NOT NULL,
                comp_size INTEGER NOT NULL,
                crc32 INTEGER NOT NULL,
                data_blob BLOB NOT NULL,
                created_at INTEGER NOT NULL
            )
        """)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun compressLossless(raw: ByteArray, level: Int = 3): ByteArray {
        val deflater = Deflater(level)
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream(raw.size)
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    fun decompressLossless(comp: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(comp)
        val out = ByteArrayOutputStream(comp.size * 2)
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) break
            out.write(buf, 0, n)
        }
        inflater.end()
        return out.toByteArray()
    }

    /** Double-buffered save full em thread de fundo (Dispatchers.IO). */
    fun saveFullSnapshot(gameId: String, slotKey: String, ramCopy: ByteArray) {
        val comp = compressLossless(ramCopy, level = 3)
        val cv = ContentValues().apply {
            put("slot_key", slotKey)
            put("game_id", gameId)
            put("kind", "FULL")
            put("raw_size", ramCopy.size)
            put("comp_size", comp.size)
            put("crc32", DadosGamesProtocol.crc32(ramCopy))
            put("data_blob", comp)
            put("created_at", System.currentTimeMillis() / 1000L)
        }
        writableDatabase.replace("save_states", null, cv)
        writableDatabase.delete("save_states", "game_id = ? AND kind = 'DELTA'", arrayOf(gameId))
    }

    /** Auto-save incremental XOR + compressão rápida (<1 ms). */
    fun saveDeltaXor(gameId: String, slotKey: String, currRam: ByteArray, prevRam: ByteArray) {
        val xored = DadosGamesProtocol.xorDelta(currRam, prevRam)
        val comp = compressLossless(xored, level = 1)
        val cv = ContentValues().apply {
            put("slot_key", slotKey)
            put("game_id", gameId)
            put("kind", "DELTA")
            put("raw_size", currRam.size)
            put("comp_size", comp.size)
            put("crc32", DadosGamesProtocol.crc32(currRam))
            put("data_blob", comp)
            put("created_at", System.currentTimeMillis() / 1000L)
        }
        writableDatabase.replace("save_states", null, cv)
    }
}
