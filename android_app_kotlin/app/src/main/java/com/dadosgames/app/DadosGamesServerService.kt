package com.dadosgames.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Base64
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
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, DadosGamesServerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DadosGamesServerService::class.java))
        }
    }

    private val running = AtomicBoolean(false)
    private val saveRepo by lazy { DadosGamesSaveRepository(this) }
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
            isRunning = true
            acquireMulticastLock()
            executor.execute { runDiscoveryLoop() }
            executor.execute { runAutoBeaconLoop() }
            executor.execute { runHttpAndWsServer() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        isRunning = false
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

    private fun runAutoBeaconLoop() {
        while (running.get()) {
            try {
                val st = AutoWifiNetworkEngine.getStatus(this)
                if (st.connected && st.ipAddress != "127.0.0.1") {
                    val msg = "$DISCOVERY_PREFIX|${st.ipAddress}|$HTTP_WS_PORT".toByteArray(Charsets.UTF_8)
                    DatagramSocket().use { sock ->
                        sock.broadcast = true
                        for (target in AutoWifiNetworkEngine.getBroadcastTargets(this)) {
                            sock.send(DatagramPacket(msg, msg.size, target, DISCOVERY_UDP_PORT))
                        }
                    }
                }
            } catch (_: Exception) {}
            try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
        }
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
                    val ip = AutoWifiNetworkEngine.getStatus(this).ipAddress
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
            socket.soTimeout = 30_000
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
                    val st = AutoWifiNetworkEngine.getStatus(this)
                    val resp = JSONObject()
                        .put("status", "ok")
                        .put("role", "phone_db")
                        .put("ip", st.ipAddress)
                        .put("internet", st.hasInternet)
                        .put("port", HTTP_WS_PORT)
                        .put("gamesCount", GameCatalogStore.listGames(this).size)
                        .toString()
                    writeHttpJson(output, 200, resp)
                }
                method == "GET" && path == "/api/library" -> writeHttpJson(output, 200, GameCatalogStore.toLibraryJson(this))
                method == "GET" && path.startsWith("/api/games/") && path.endsWith("/download") -> {
                    val id = path.removePrefix("/api/games/").removeSuffix("/download").trim('/')
                    streamGameToTv(output, id, headers["range"])
                }
                                method == "GET" && path.startsWith("/api/games/") && path.endsWith("/stream") -> {
                    val id = path.removePrefix("/api/games/").removeSuffix("/stream").trim('/')
                    streamGameToTv(output, id, headers["range"])
                }
                method == "GET" && path.startsWith("/api/games/") && path.endsWith("/cover") -> {
                    val id = path.removePrefix("/api/games/").removeSuffix("/cover").trim('/')
                    writeLightCoverSvg(output, id)
                }
                method == "GET" && path == "/api/saves" -> writeHttpJson(output, 200, saveRepo.listSaves())
                method == "GET" && path.startsWith("/api/saves/") -> {
                    val id = path.removePrefix("/api/saves/").trim('/')
                    writeHttpJson(output, 200, saveRepo.listSaves(id))
                }
                method == "POST" && path == "/api/saves" -> {
                    val raw = bodyBytes.toString(Charsets.UTF_8).trim()
                    if (raw.startsWith("{")) {
                        val obj = JSONObject(raw)
                        val gameId = obj.optString("gameId", "global").ifBlank { "global" }
                        val stage = obj.optString("stage", obj.optString("level", ""))
                        val res = saveRepo.saveStageJson(gameId, stage, raw)
                        writeHttpJson(output, 200, res.toString())
                    } else writeHttpJson(output, 400, """{"ok":false,"error":"JSON invalido"}""")
                }
                method == "GET" && path == "/api/runtime/status" -> writeHttpJson(output, 200, PhoneGameRuntimeEngine.statusJson(this))
                method == "POST" && path == "/api/runtime/launch" -> {
                    val raw = bodyBytes.toString(Charsets.UTF_8).trim()
                    val gid = if (raw.startsWith("{")) JSONObject(raw).optString("gameId") else ""
                    val res = PhoneGameRuntimeEngine.launch(this, gid)
                    writeHttpJson(output, if (res.optBoolean("ok")) 200 else 404, res.toString())
                }
                method == "POST" && path == "/api/runtime/stop" -> writeHttpJson(output, 200, PhoneGameRuntimeEngine.stop().toString())
                method == "GET" && path.startsWith("/play/") -> {
                    val id = path.removePrefix("/play/").trim('/')
                    servePlayableHtml(output, id)
                }
                method == "GET" && path == "/api/vpu/status" -> writeHttpJson(output, 200, DadosGamesVpuProcessor.statusJson(this))
                method == "GET" && path == "/api/config" -> writeHttpJson(output, 200, GraphicsProfileStore.toJson(this).toString())
                method == "POST" && path == "/api/config" -> {
                    val raw = bodyBytes.toString(Charsets.UTF_8).trim()
                    if (raw.startsWith("{")) {
                        currentConfigJson = raw
                        writeHttpJson(output, 200, """{"ok":true,"version":${GameCatalogStore.getVersion(this)}}""")
                    } else writeHttpJson(output, 400, """{"ok":false,"error":"JSON invalido"}""")
                }
                else -> writeHttpJson(output, 404, """{"error":"Rota nao encontrada"}""")
            }
        } catch (_: Exception) {
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun streamGameToTv(output: OutputStream, id: String, rangeHeader: String? = null) {
        val game = GameCatalogStore.getById(this, id)
        if (game == null) {
            writeHttpJson(output, 404, """{"error":"Jogo nao encontrado"}""")
            return
        }
        val inputStream = try { contentResolver.openInputStream(Uri.parse(game.uriString)) } catch (_: Exception) { null }
        if (inputStream == null) {
            writeHttpJson(output, 410, """{"error":"Permissao expirada. Reimporte o arquivo no celular."}""")
            return
        }
        inputStream.use { stream ->
            val safeName = game.name.replace("\"", "_")
            val lenHeader = if (game.sizeBytes > 0L) "Content-Length: ${game.sizeBytes}\r\n" else ""
            var startByte = 0L
            var endByte = if (game.sizeBytes > 0L) game.sizeBytes - 1L else -1L
            var partial = false
            if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=") && game.sizeBytes > 0L) {
                val spec = rangeHeader.removePrefix("bytes=").substringBefore(",").trim().split("-")
                val s = spec.getOrNull(0)?.toLongOrNull()
                val e = spec.getOrNull(1)?.toLongOrNull()
                if (s != null && s >= 0L && s < game.sizeBytes) {
                    startByte = s
                    if (e != null && e >= s && e < game.sizeBytes) endByte = e
                    partial = true
                }
            }
            if (startByte > 0L) stream.skip(startByte)
            val contentLen = if (endByte >= startByte) (endByte - startByte + 1L) else game.sizeBytes
            val statusLine = if (partial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
            val rangeLine = if (partial) "Content-Range: bytes $startByte-$endByte/${game.sizeBytes}\r\n" else ""
            val lenLine = if (contentLen > 0L) "Content-Length: $contentLen\r\n" else lenHeader
            val header = "$statusLine\r\nContent-Type: application/octet-stream\r\nAccept-Ranges: bytes\r\n$rangeLine$lenLine" +
                "Content-Disposition: inline; filename=\"$safeName\"\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
            output.write(header.toByteArray(Charsets.UTF_8))
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
            }
            output.flush()
        }
    }

    private fun handleWebSocketUpgrade(socket: Socket, input: BufferedInputStream, output: OutputStream, headers: Map<String, String>) {
        val key = headers["sec-websocket-key"] ?: return
        val accept = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
        output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray(Charsets.UTF_8))
        output.flush()
        socket.soTimeout = 0
        sendWsFrame(output, 0x1, GameCatalogStore.toLibraryJson(this).toByteArray(Charsets.UTF_8))
        while (running.get() && !socket.isClosed) {
            val frame = readWsFrame(input) ?: break
            when (frame.first) {
                0x8 -> break
                0x9 -> sendWsFrame(output, 0xA, frame.second)
                0x1 -> sendWsFrame(output, 0x1, GameCatalogStore.toLibraryJson(this).toByteArray(Charsets.UTF_8))
                0x2 -> {
                    val res = saveRepo.saveBinaryFrame("ws_dgm1", "dgm1_live", frame.second, "ws_binary")
                    sendWsFrame(output, 0x1, res.put("type", "DGM1_SAVED").toString().toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    private fun readHttpHeaders(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read(); if (b == -1) return null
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


    private fun writeLightCoverSvg(output: OutputStream, id: String) {
        val g = GameCatalogStore.getById(this, id)
        val title = (g?.name ?: "Jogo").take(26).replace("<", "").replace(">", "").replace("&", "e")
        val sysTag = (g?.platform ?: "PS5").replace("<", "").replace(">", "")
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"320\" height=\"180\" viewBox=\"0 0 320 180\">" +
            "<defs><linearGradient id=\"g\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\"><stop offset=\"0\" stop-color=\"#060A18\"/><stop offset=\"1\" stop-color=\"#3B0764\"/></linearGradient></defs>" +
            "<rect width=\"320\" height=\"180\" rx=\"18\" fill=\"url(#g)\" stroke=\"#38BDF8\" stroke-width=\"4\"/>" +
            "<text x=\"24\" y=\"52\" fill=\"#38BDF8\" font-family=\"sans-serif\" font-size=\"18\" font-weight=\"bold\">$sysTag</text>" +
            "<text x=\"24\" y=\"112\" fill=\"#FFFFFF\" font-family=\"sans-serif\" font-size=\"20\" font-weight=\"bold\">$title</text>" +
            "<text x=\"24\" y=\"150\" fill=\"#94A3B8\" font-family=\"sans-serif\" font-size=\"13\">Hospedado em tempo real • Dados Games</text></svg>"
        val body = svg.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: image/svg+xml; charset=utf-8\r\nContent-Length: ${body.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
    }

    private fun servePlayableHtml(output: OutputStream, id: String) {
        val g = GameCatalogStore.getById(this, id)
        if (g == null) {
            writeHttpJson(output, 404, "{\"error\":\"Jogo nao encontrado\"}")
            return
        }
        val stream = try { contentResolver.openInputStream(Uri.parse(g.uriString)) } catch (_: Exception) { null }
        if (stream == null) {
            writeHttpJson(output, 410, "{\"error\":\"Permissao expirada. Reimporte o arquivo.\"}")
            return
        }
        stream.use { input ->
            val bytes = input.readBytes()
            val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
            output.write(header.toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.flush()
        }
    }

    private fun writeHttpJson(output: OutputStream, status: Int, json: String) {
        val body = json.toByteArray(Charsets.UTF_8)
        val statusText = when (status) { 200 -> "OK"; 400 -> "Bad Request"; 410 -> "Gone"; else -> "Not Found" }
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
        if (masked) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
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
        val st = AutoWifiNetworkEngine.getStatus(this)
        val count = GameCatalogStore.listGames(this).size
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Dados Games Wi-Fi Automatico", NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Dados Games v1.0 • $count jogos")
                .setContentText("${st.transport} OK • ${st.ipAddress}:$HTTP_WS_PORT")
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .build()
        }
        @Suppress("DEPRECATION")
        return Notification.Builder(this)
            .setContentTitle("Dados Games v1.0 • $count jogos")
            .setContentText("${st.transport} OK • ${st.ipAddress}:$HTTP_WS_PORT")
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .build()
    }
}
