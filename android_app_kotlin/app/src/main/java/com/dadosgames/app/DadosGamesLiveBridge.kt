package com.dadosgames.app

import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Cliente WebSocket binário (frames DGM1) para sincronizar celular ↔ TV Philco 40" ao vivo. */
class DadosGamesLiveBridge(
    private val wsUrl: String,
    private val authToken: String = "dados-games-tv40",
    private val onBinaryFrame: (ByteArray) -> Unit
) {
    private val client = OkHttpClient.Builder().pingInterval(10, TimeUnit.SECONDS).build()
    private val seq = AtomicInteger(0)
    private var ws: WebSocket? = null

    fun connect() {
        val req = Request.Builder().url(wsUrl).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val authJson = """{"role":"phone_db","token":"$authToken","lastSeq":${seq.get()}}""".toByteArray()
                val frame = DadosGamesProtocol.encodeFrame(DadosGamesProtocol.MSG_AUTH, authJson, seq.incrementAndGet())
                webSocket.send(frame.toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onBinaryFrame(bytes.toByteArray())
            }
        })
    }

    fun pushGameUpsert(payloadBytes: ByteArray) {
        val frame = DadosGamesProtocol.encodeFrame(
            DadosGamesProtocol.MSG_GAME_UPSERT,
            payloadBytes,
            seq.incrementAndGet(),
            DadosGamesProtocol.CODEC_ZSTD_FULL,
            flags = 0x01
        )
        ws?.send(frame.toByteString())
    }

    fun close() {
        ws?.close(1000, "Encerrado")
        ws = null
    }
}
