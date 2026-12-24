package com.dadosgames.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DadosGamesServerService : Service() {

    companion object {
        const val HTTP_WS_PORT = 8766
        const val DISCOVERY_UDP_PORT = 8767
        const val DISCOVERY_REQUEST = "DISCOVER_DADOS_GAMES_V1"
        const val DISCOVERY_PREFIX = "DADOS_GAMES_V1_OK"
        const val AUTH_TOKEN = "dados-games-tv40"
        private const val CHANNEL_ID = "dados_games_server_channel"
        private const val NOTIF_ID = 8766
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        @Volatile
        var libraryJsonProvider: (() -> String)? = null

        fun start(context: Context) {
            val intent = Intent(context, DadosGamesServerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private val running = AtomicBoolean(false)
    private val catalogVersion = AtomicInteger(1)
    private val executor = Executors.newCachedThreadPool()
    private var httpServer: ServerSocket? = null
    private var udpDiscovery: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    private var currentConfigJson: String = JSONObject()
        .put("quality", "1080p60")
        .put("codec", "CODEC_ZSTD_FULL")
        .put("token", AUTH_TOKEN)
        .toString()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification())
        if (running.compareAndSet(false, true)) {
            acquireMulticastLock()
            executor.execute { runDiscoveryLoop() }
            executor.execute { runHttpAndWsServer() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        try { httpServer?.close() } catch (_: Exception) {}
        try { udpDiscovery?.close() } catch (_: Exception) {}
        try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Exception) {}
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun acquireMulticastLock() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wm?.createMulticastLock("dados_games_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
    }

    private fun runDiscoveryLoop() {
        try {
            val sock = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(DISCOVERY_UDP_PORT))
            }
            udpDiscovery = sock
            val buf = ByteArray(512)
            while (running.get()) {
                val packet = DatagramPacket(buf, buf.size)
                sock.receive(packet)
                val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                if (msg == DISCOVERY_REQUEST) {
                    val ip = NetworkUtils.getLocalWifiIp(this)
                    val reply = "$DISCOVERY_PREFIX|$ip|$HTTP_WS_PORT".toByteArray(Charsets.UTF_8)
                    sock.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                }
            }
        } catch (_: Exception) {}
    }

    private fun runHttpAndWsServer() {
        try {
            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(HTTP_WS_PORT))
            }
            httpServer = server
            while (running.get()) {
                val client = server.accept()
                executor.execute { handleClient(client) }
            }
        } catch (_: Exception) {}
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val headerBytes = readHttpHeaders(input) ?: return
            val lines = headerBytes.toString(Charsets.UTF_8).split("\r\n")
            if (lines.isEmpty()) return
            val reqParts = lines[0].split(" ")
            if (reqParts.size < 2) return
            val method = reqParts[0].uppercase()
            val path = reqParts[1].substringBefore("?")

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
            }

            if (headers["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
                handleWebSocketUpgrade(socket, input, output, headers)
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)

            when {
                method == "GET" && path == "/api/health" -> {
                    val resp = JSONObject()
                        .put("status", "ok")
                        .put("role", "phone_db")
                        .put("protocol", "DGM1")
                        .put("ip", NetworkUtils.getLocalWifiIp(this))
                        .put("port", HTTP_WS_PORT)
                        .toString()
                    writeHttpJson(output, 200, resp)
                }
                method == "GET" && path == "/api/library" -> {
                    val payload = libraryJsonProvider?.invoke() ?: JSONObject()
                        .put("version", catalogVersion.get())
                        .put("role", "phone_db")
                        .put("games", JSONArray())
                        .toString()
                    writeHttpJson(output, 200, payload)
                }
                method == "GET" && path == "/api/config" -> writeHttpJson(output, 200, currentConfigJson)
                method == "POST" && path == "/api/config" -> {
                    val raw = bodyBytes.toString(Charsets.UTF_8).trim()
                    if (raw.startsWith("{")) {
                        currentConfigJson = raw
                        catalogVersion.incrementAndGet()
                        writeHttpJson(output, 200, """{"ok":true,"version":${catalogVersion.get()}}""")
                    } else {
                        writeHttpJson(output, 400, """{"ok":false,"error":"JSON invalido"}""")
                    }
                }
                else -> writeHttpJson(output, 404, """{"error":"Rota nao encontrada"}""")
            }
        } catch (_: Exception) {
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun handleWebSocketUpgrade(socket: Socket, input: BufferedInputStream, output: OutputStream, headers: Map<String, String>) {
        val key = headers["sec-websocket-key"] ?: return
        val accept = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
        val response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
        output.write(response.toByteArray(Charsets.UTF_8))
        output.flush()
        socket.soTimeout = 0

        sendWsFrame(output, 0x1, JSONObject().put("type", "MSG_AUTH_OK").put("role", "phone_db").put("token", AUTH_TOKEN).toString().toByteArray(Charsets.UTF_8))

        while (running.get() && !socket.isClosed) {
            val frame = readWsFrame(input) ?: break
            when (frame.first) {
                0x8 -> break
                0x9 -> sendWsFrame(output, 0xA, frame.second)
                0x1 -> sendWsFrame(output, 0x1, """{"type":"MSG_ACK","size":${frame.second.size}}""".toByteArray(Charsets.UTF_8))
                0x2 -> sendWsFrame(output, 0x1, """{"type":"DGM1_FRAME_OK","size":${frame.second.size}}""".toByteArray(Charsets.UTF_8))
            }
        }
    }

    private fun readHttpHeaders(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                else -> 0
            }
            if (matched == 4) return out.toByteArray()
            if (out.size() > 16_384) return null
        }
    }

    private fun readExact(input: BufferedInputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n <= 0) break
            read += n
        }
        return buf
    }

    private fun writeHttpJson(output: OutputStream, status: Int, json: String) {
        val body = json.toByteArray(Charsets.UTF_8)
        val statusText = if (status == 200) "OK" else if (status == 400) "Bad Request" else "Not Found"
        val header = "HTTP/1.1 $status $statusText\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${body.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
    }

    private fun readWsFrame(input: BufferedInputStream): Pair<Int, ByteArray>? {
        val b1 = input.read(); if (b1 == -1) return null
        val b2 = input.read(); if (b2 == -1) return null
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        var len = (b2 and 0x7F).toLong()
        if (len == 126L) {
            val hi = input.read(); val lo = input.read()
            if (hi == -1 || lo == -1) return null
            len = ((hi shl 8) or lo).toLong()
        } else if (len == 127L) {
            len = 0
            for (i in 0 until 8) {
                val c = input.read(); if (c == -1) return null
                len = (len shl 8) or c.toLong()
            }
        }
        if (len > 4 * 1024 * 1024) return null
        val mask = if (masked) readExact(input, 4) else ByteArray(0)
        val payload = readExact(input, len.toInt())
        if (masked) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return opcode to payload
    }

    private fun sendWsFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        synchronized(output) {
            output.write(0x80 or (opcode and 0x0F))
            if (payload.size < 126) output.write(payload.size)
            else {
                output.write(126)
                output.write((payload.size shr 8) and 0xFF)
                output.write(payload.size and 0xFF)
            }
            output.write(payload)
            output.flush()
        }
    }

    private fun buildNotification(): Notification {
        val ip = NetworkUtils.getLocalWifiIp(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Dados Games Servidor Local", NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Dados Games v1.0 Online")
                .setContentText("Wi-Fi ativo: http://$ip:$HTTP_WS_PORT (UDP $DISCOVERY_UDP_PORT)")
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .build()
        }
        @Suppress("DEPRECATION")
        return Notification.Builder(this)
            .setContentTitle("Dados Games v1.0 Online")
            .setContentText("Wi-Fi ativo: http://$ip:$HTTP_WS_PORT")
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .build()
    }
}
