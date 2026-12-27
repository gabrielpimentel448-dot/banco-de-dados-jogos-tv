package com.dadosgames.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class ScreenBroadcastService : Service() {

    companion object {
        const val ACTION_START = "com.dadosgames.app.SCREEN_STREAM_START"
        const val ACTION_STOP = "com.dadosgames.app.SCREEN_STREAM_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA_INTENT = "data_intent"
        private const val CHANNEL_ID = "dg_screen_broadcast_v5"
        private const val NOTIF_ID = 8768

        @Volatile var isRunning: Boolean = false
            private set
        @Volatile var activePort: Int = 8768
            private set
        @Volatile var activeProfile: EmulatorCoreManager.PerfProfile = EmulatorCoreManager.PerfProfile.AUTO
            private set

        fun applyProfile(profile: EmulatorCoreManager.PerfProfile) {
            activeProfile = profile
        }

        fun start(activity: Activity, resultCode: Int, data: Intent) {
            activeProfile = EmulatorCoreManager.getProfile(activity)
            activePort = EmulatorCompatConfig.getStreamPort(activity)
            val intent = Intent(activity, ScreenBroadcastService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA_INTENT, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(intent)
            else activity.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenBroadcastService::class.java).apply { action = ACTION_STOP })
        }
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var serverThread: Thread? = null
    private var serverSocket: ServerSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val running = AtomicBoolean(false)
    private val latestJpeg = AtomicReference<ByteArray?>(null)
    private val clients = CopyOnWriteArrayList<OutputStream>()
    private val reusableOut = ByteArrayOutputStream(131072)

    private val frameCounter = AtomicInteger(0)
    private val droppedCounter = AtomicInteger(0)
    private val byteCounter = AtomicLong(0L)
    @Volatile private var currentFps = 0
    @Volatile private var currentKbps = 0L
    @Volatile private var lastEncodeMs = 0L
    @Volatile private var adaptiveQuality = 66
    @Volatile private var adaptiveIntervalMs = 33L
    private var statWindowStart = System.currentTimeMillis()
    private var lastFrameMs = 0L
    private var capWidth = 960
    private var capHeight = 540

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { shutdownAll(); stopSelf(); return START_NOT_STICKY }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val dataIntent = intent.getParcelableExtra<Intent>(EXTRA_DATA_INTENT)
                if (resultCode == Activity.RESULT_OK && dataIntent != null) {
                    val p = EmulatorCoreManager.getProfile(this)
                    activeProfile = p
                    activePort = EmulatorCompatConfig.getStreamPort(this)
                    capWidth = p.width; capHeight = p.height
                    adaptiveQuality = p.jpegQuality; adaptiveIntervalMs = p.minFrameMs
                    acquireLocks()
                    startForegroundNotification(p)
                    startCapture(resultCode, dataIntent)
                    startHttpServer()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DadosGames::StreamWakeLock").apply { acquire(4 * 60 * 60 * 1000L) }
        } catch (_: Exception) {}
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "DadosGames::StreamWifiLock").apply { acquire() }
        } catch (_: Exception) {}
    }

    private fun startForegroundNotification(p: EmulatorCoreManager.PerfProfile) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Dados Games v5 — TV", NotificationManager.IMPORTANCE_LOW))
        }
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
        startForeground(
            NOTIF_ID,
            b.setContentTitle("Dados Games v5 → TV (:$activePort)")
                .setContentText("Modo ${p.id.uppercase()} • WifiLock ativo")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .build()
        )
    }

    private fun startCapture(resultCode: Int, dataIntent: Intent) {
        if (running.getAndSet(true)) return
        isRunning = true

        val dpi = resources.displayMetrics.densityDpi
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mpm.getMediaProjection(resultCode, dataIntent)
        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { shutdownAll(); stopSelf() }
        }, null)

        captureThread = HandlerThread("DGCapV5").apply { start() }
        val handler = Handler(captureThread!!.looper)

        imageReader = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val p = activeProfile
            val now = System.currentTimeMillis()
            val targetInterval = if (p.adaptive) adaptiveIntervalMs else p.minFrameMs
            if (now - lastFrameMs < targetInterval) {
                reader.acquireLatestImage()?.close()
                droppedCounter.incrementAndGet()
                return@setOnImageAvailableListener
            }
            val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            lastFrameMs = now
            val t0 = System.currentTimeMillis()
            try {
                val plane = img.planes[0]
                val buf = plane.buffer
                val rawBmp = Bitmap.createBitmap(
                    capWidth + (plane.rowStride - plane.pixelStride * capWidth) / plane.pixelStride,
                    capHeight, Bitmap.Config.ARGB_8888
                )
                rawBmp.copyPixelsFromBuffer(buf)
                val frameBmp = if (rawBmp.width != capWidth) Bitmap.createBitmap(rawBmp, 0, 0, capWidth, capHeight) else rawBmp
                val q = if (p.adaptive) adaptiveQuality else p.jpegQuality
                val bytes = synchronized(reusableOut) {
                    reusableOut.reset()
                    frameBmp.compress(Bitmap.CompressFormat.JPEG, q, reusableOut)
                    reusableOut.toByteArray()
                }
                if (frameBmp !== rawBmp) frameBmp.recycle()
                rawBmp.recycle()

                val encodeMs = System.currentTimeMillis() - t0
                lastEncodeMs = encodeMs
                if (p.adaptive) {
                    when {
                        encodeMs > 28L -> {
                            adaptiveQuality = (adaptiveQuality - 3).coerceAtLeast(45)
                            adaptiveIntervalMs = (adaptiveIntervalMs + 3L).coerceAtMost(60L)
                        }
                        encodeMs < 14L -> {
                            adaptiveQuality = (adaptiveQuality + 2).coerceAtMost(78)
                            adaptiveIntervalMs = (adaptiveIntervalMs - 2L).coerceAtLeast(28L)
                        }
                    }
                }

                latestJpeg.set(bytes)
                broadcastFrame(bytes)

                frameCounter.incrementAndGet()
                byteCounter.addAndGet(bytes.size.toLong())
                val elapsed = now - statWindowStart
                if (elapsed >= 1000L) {
                    currentFps = ((frameCounter.getAndSet(0) * 1000L) / elapsed).toInt()
                    currentKbps = (byteCounter.getAndSet(0L) * 8L) / elapsed
                    statWindowStart = now
                }
            } catch (_: Exception) {
            } finally {
                img.close()
            }
        }, handler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "DadosGamesV5TV", capWidth, capHeight, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, handler
        )
    }

    private fun broadcastFrame(jpeg: ByteArray) {
        if (clients.isEmpty()) return
        val header = ("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n").toByteArray()
        val tail = "\r\n".toByteArray()
        for (out in clients) {
            try { out.write(header); out.write(jpeg); out.write(tail); out.flush() }
            catch (_: Exception) { clients.remove(out); try { out.close() } catch (_: Exception) {} }
        }
    }

    private fun startHttpServer() {
        serverThread = Thread {
            try {
                serverSocket = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(activePort)) }
                while (running.get()) {
                    val sock = serverSocket?.accept() ?: break
                    try { sock.tcpNoDelay = true; sock.sendBufferSize = 262144 } catch (_: Exception) {}
                    Thread { handleClient(sock) }.start()
                }
            } catch (_: Exception) {}
        }.apply { start() }
    }

    private fun handleClient(sock: Socket) {
        try {
            sock.soTimeout = 10000
            val reader = sock.getInputStream().bufferedReader()
            val reqLine = reader.readLine() ?: return
            while (true) { val h = reader.readLine() ?: break; if (h.isEmpty()) break }
            val out = BufferedOutputStream(sock.getOutputStream(), 65536)
            when {
                reqLine.contains("/api/screen/profile") -> {
                    val mode = when {
                        reqLine.contains("mode=auto") -> EmulatorCoreManager.PerfProfile.AUTO
                        reqLine.contains("mode=quality") -> EmulatorCoreManager.PerfProfile.QUALITY
                        reqLine.contains("mode=balanced") -> EmulatorCoreManager.PerfProfile.BALANCED
                        else -> EmulatorCoreManager.PerfProfile.TURBO
                    }
                    EmulatorCoreManager.setProfile(this, mode)
                    adaptiveQuality = mode.jpegQuality; adaptiveIntervalMs = mode.minFrameMs
                    val b = """{"ok":true,"profile":"${mode.id}","adaptive":${mode.adaptive},"quality":${mode.jpegQuality}}""".toByteArray()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: ${b.size}\r\n\r\n".toByteArray())
                    out.write(b); out.flush(); sock.close()
                }
                reqLine.contains("/api/screen/status") -> {
                    val p = activeProfile
                    val q = if (p.adaptive) adaptiveQuality else p.jpegQuality
                    val b = """{"running":${running.get()},"port":$activePort,"clients":${clients.size},"fps":$currentFps,"kbps":$currentKbps,"encode_ms":$lastEncodeMs,"dropped":${droppedCounter.get()},"profile":"${p.id}","adaptive":${p.adaptive},"quality":$q,"resolution":"${capWidth}x${capHeight}"}""".toByteArray()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: ${b.size}\r\n\r\n".toByteArray())
                    out.write(b); out.flush(); sock.close()
                }
                reqLine.contains("/api/screen/snapshot") -> {
                    val jpg = latestJpeg.get()
                    if (jpg != null) {
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: ${jpg.size}\r\n\r\n".toByteArray())
                        out.write(jpg)
                    } else out.write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray())
                    out.flush(); sock.close()
                }
                else -> {
                    sock.soTimeout = 0
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=frame\r\nCache-Control: no-cache, no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    clients.add(out)
                    latestJpeg.get()?.let { broadcastFrame(it) }
                }
            }
        } catch (_: Exception) {
            try { sock.close() } catch (_: Exception) {}
        }
    }

    private fun shutdownAll() {
        running.set(false); isRunning = false
        for (c in clients) try { c.close() } catch (_: Exception) {}
        clients.clear()
        try { serverSocket?.close() } catch (_: Exception) {}; serverSocket = null
        try { virtualDisplay?.release() } catch (_: Exception) {}; virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}; imageReader = null
        try { mediaProjection?.stop() } catch (_: Exception) {}; mediaProjection = null
        try { captureThread?.quitSafely() } catch (_: Exception) {}; captureThread = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}; wakeLock = null
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}; wifiLock = null
    }

    override fun onDestroy() { shutdownAll(); super.onDestroy() }
}
