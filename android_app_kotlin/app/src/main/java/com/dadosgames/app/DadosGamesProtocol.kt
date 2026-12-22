package com.dadosgames.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Protocolo binário DGM1 (24B header big-endian + payload + CRC32). Zero JSON pesado. */
object DadosGamesProtocol {
    val MAGIC = byteArrayOf(0x44, 0x47, 0x4D, 0x31) // "DGM1"
    const val SCHEMA_VER: Byte = 1
    const val HEADER_SIZE = 24

    const val MSG_AUTH: Byte = 0x01
    const val MSG_CATALOG_SYNC: Byte = 0x02
    const val MSG_GAME_UPSERT: Byte = 0x03
    const val MSG_GAME_DELETE: Byte = 0x04
    const val MSG_SAVE_FULL: Byte = 0x05
    const val MSG_SAVE_DELTA_XOR: Byte = 0x06
    const val MSG_REQUEST_LOAD: Byte = 0x07
    const val MSG_ACK_SEQ: Byte = 0x08

    const val CODEC_RAW: Byte = 0x00
    const val CODEC_LZ4_XOR: Byte = 0x01
    const val CODEC_ZSTD_FULL: Byte = 0x02

    fun crc32(data: ByteArray): Int {
        val c = CRC32()
        c.update(data)
        return c.value.toInt()
    }

    fun encodeFrame(msgType: Byte, payload: ByteArray, seq: Int, codec: Byte = CODEC_RAW, flags: Byte = 0): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC)
        buf.put(SCHEMA_VER)
        buf.put(msgType)
        buf.put(codec)
        buf.put(flags)
        buf.putInt(seq)
        buf.putInt((System.currentTimeMillis() / 1000L).toInt())
        buf.putInt(payload.size)
        buf.putInt(crc32(payload))
        buf.put(payload)
        return buf.array()
    }

    fun xorDelta(curr: ByteArray, prev: ByteArray): ByteArray {
        val out = ByteArray(curr.size)
        for (i in curr.indices) {
            val p = if (i < prev.size) prev[i].toInt() else 0
            out[i] = (curr[i].toInt() xor p).toByte()
        }
        return out
    }
}
