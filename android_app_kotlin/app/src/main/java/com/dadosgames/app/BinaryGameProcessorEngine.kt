package com.dadosgames.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale

class BinaryGameProcessorEngine private constructor(private val appContext: Context) :
    SQLiteOpenHelper(appContext, "dados_games_binary_wal.db", null, 1) {

    companion object {
        @Volatile
        private var instance: BinaryGameProcessorEngine? = null

        private val GAME_EXTS = setOf(
            "iso", "chd", "cso", "bin", "img", "zip", "7z", "pkg", "pbp",
            "rom", "html", "nes", "snes", "smc", "sfc", "gba", "nds", "n64", "z64"
        )

        private val SERIAL_REGEX = Regex("(SLUS|SCUS|SLES|SCES|SLPS|SLPM|ULUS|ULES|NPUB|NPEB|BLUS|BLES)[_-]?\\d{3}\\.?\\d{2}")

        fun getInstance(context: Context): BinaryGameProcessorEngine {
            return instance ?: synchronized(this) {
                instance ?: BinaryGameProcessorEngine(context.applicationContext).also { instance = it }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS binary_games_index (
                game_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                file_path TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                sha256_fast TEXT NOT NULL,
                magic_hex TEXT NOT NULL,
                volume_id TEXT NOT NULL,
                platform TEXT NOT NULL,
                chunk_size INTEGER NOT NULL,
                total_chunks INTEGER NOT NULL,
                vpu_profile_json TEXT NOT NULL,
                logo_svg TEXT NOT NULL,
                tv_ready INTEGER NOT NULL DEFAULT 1,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS binary_games_index")
        onCreate(db)
    }

    fun processFile(file: File): JSONObject {
        val size = file.length()
        val ext = file.extension.lowercase(Locale.ROOT)
        val title = file.nameWithoutExtension.replace('_', ' ').trim()

        var magicHex = "00000000"
        var volumeId = ""
        var serial = ""

        val md = MessageDigest.getInstance("SHA-256")
        md.update(size.toString().toByteArray())
        md.update(file.name.toByteArray())

        RandomAccessFile(file, "r").use { raf ->
            val headLen = minOf(65536L, size).toInt()
            if (headLen > 0) {
                val headBuf = ByteArray(headLen)
                raf.seek(0)
                raf.readFully(headBuf)
                md.update(headBuf)
                magicHex = headBuf.take(8).joinToString("") { "%02X".format(it) }
                val headAscii = String(headBuf, Charsets.ISO_8859_1)
                SERIAL_REGEX.find(headAscii)?.let { serial = it.value }
            }

            // Leitura do Primary Volume Descriptor ISO-9660 (setor 16 = 0x8000)
            if (size > 0x8800L) {
                val pvd = ByteArray(2048)
                raf.seek(0x8000L)
                raf.readFully(pvd)
                md.update(pvd)
                val cdMagic = String(pvd, 1, 5, Charsets.ISO_8859_1)
                if (cdMagic == "CD001") {
                    volumeId = String(pvd, 40, 32, Charsets.ISO_8859_1).trim()
                }
                if (serial.isEmpty()) {
                    val pvdAscii = String(pvd, Charsets.ISO_8859_1)
                    SERIAL_REGEX.find(pvdAscii)?.let { serial = it.value }
                }
            }

            // Amostra binaria do meio e do fim para hash rapido sem carregar GBs na RAM
            if (size > 262144L) {
                val midBuf = ByteArray(65536)
                raf.seek(size / 2L)
                raf.readFully(midBuf)
                md.update(midBuf)

                val tailBuf = ByteArray(65536)
                raf.seek(size - 65536L)
                raf.readFully(tailBuf)
                md.update(tailBuf)
            }
        }

        val shaFast = md.digest().joinToString("") { "%02x".format(it) }
        val gameId = "bin_${shaFast.take(12)}"
        val platform = detectPlatform(ext, size, magicHex, title)
        val chunkSize = when {
            size >= 2_000_000_000L -> 1_048_576
            size >= 100_000_000L -> 524_288
            else -> 262_144
        }
        val totalChunks = ((size + chunkSize - 1L) / chunkSize).coerceAtLeast(1L).toInt()
        val displaySerial = when {
            serial.isNotEmpty() -> serial
            volumeId.isNotEmpty() -> volumeId
            else -> "BIN-${shaFast.take(6).uppercase(Locale.ROOT)}"
        }

        val vpuProfile = JSONObject().apply {
            put("mode", "TV_LIGHT_OFFLOAD")
            put("zero_copy_stream", true)
            put("chunk_size_bytes", chunkSize)
            put("total_chunks", totalChunks)
            put("target_tv_res", "1280x720")
            put("target_fps", 60)
            put("vpu_workers", Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
            put("magic_hex", magicHex)
            put("serial", displaySerial)
        }

        val logoSvg = generateSvgLogo(title, platform, displaySerial, formatBytes(size))

        val cv = ContentValues().apply {
            put("game_id", gameId)
            put("title", title)
            put("file_path", file.absolutePath)
            put("size_bytes", size)
            put("sha256_fast", shaFast)
            put("magic_hex", magicHex)
            put("volume_id", displaySerial)
            put("platform", platform)
            put("chunk_size", chunkSize)
            put("total_chunks", totalChunks)
            put("vpu_profile_json", vpuProfile.toString())
            put("logo_svg", logoSvg)
            put("tv_ready", 1)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "binary_games_index",
            null,
            cv,
            SQLiteDatabase.CONFLICT_REPLACE
        )

        val cacheDir = File(appContext.filesDir, "binary_cache").apply { mkdirs() }
        File(cacheDir, "logo_$gameId.svg").writeText(logoSvg)

        return JSONObject().apply {
            put("game_id", gameId)
            put("title", title)
            put("file_path", file.absolutePath)
            put("size_bytes", size)
            put("size_label", formatBytes(size))
            put("platform", platform)
            put("serial", displaySerial)
            put("magic_hex", magicHex)
            put("sha256_fast", shaFast)
            put("engine", "stream")
            put("source", "dados_games")
            put("vpu_profile", vpuProfile)
        }
    }

    fun processAllKnownFoldersAsync(activity: Activity?) {
        Thread {
            val roots = listOfNotNull(
                appContext.filesDir,
                appContext.getExternalFilesDir(null),
                File(Environment.getExternalStorageDirectory(), "Download"),
                File(Environment.getExternalStorageDirectory(), "Games"),
                File(Environment.getExternalStorageDirectory(), "DadosGames"),
                File(Environment.getExternalStorageDirectory(), "ROMs")
            ).distinctBy { it.absolutePath }

            val found = mutableListOf<File>()
            for (root in roots) {
                if (root.exists() && root.isDirectory) {
                    collectGameFiles(root, 0, found)
                }
            }

            val manifestArr = JSONArray()
            var okCount = 0
            for (f in found.distinctBy { it.absolutePath }) {
                try {
                    manifestArr.put(processFile(f))
                    okCount++
                } catch (_: Exception) {
                }
            }

            val cacheDir = File(appContext.filesDir, "binary_cache").apply { mkdirs() }
            val manifestObj = JSONObject().apply {
                put("engine", "DadosGames_Binary_WAL_v2")
                put("tv_offload", true)
                put("total_processed", okCount)
                put("updated_at", System.currentTimeMillis())
                put("games", manifestArr)
            }
            File(cacheDir, "tv_binary_manifest.json").writeText(manifestObj.toString(2))

            activity?.runOnUiThread {
                Toast.makeText(
                    activity,
                    "Motor Binário: $okCount jogo(s) indexados (SQLite WAL + Logos SVG + Perfil Leve TV)!",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun collectGameFiles(dir: File, depth: Int, out: MutableList<File>) {
        if (depth > 3) return
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".") && f.name != "Android") {
                    collectGameFiles(f, depth + 1, out)
                }
            } else if (f.isFile && f.length() > 1024L) {
                val ext = f.extension.lowercase(Locale.ROOT)
                if (ext in GAME_EXTS) {
                    out.add(f)
                }
            }
        }
    }

    private fun detectPlatform(ext: String, size: Long, magicHex: String, title: String): String {
        val up = title.uppercase(Locale.ROOT)
        return when {
            up.contains("PS2") || (ext in setOf("iso", "chd") && size > 750_000_000L) -> "PS2"
            up.contains("PSP") || ext == "cso" || magicHex.startsWith("4349534F") -> "PSP"
            up.contains("PS1") || ext in setOf("bin", "pbp") -> "PS1"
            ext == "html" -> "HTML5"
            ext in setOf("zip", "7z") -> if (size > 1_000_000_000L) "PS2-PACK" else "ARCADE-PACK"
            else -> ext.uppercase(Locale.ROOT)
        }
    }

    private fun generateSvgLogo(title: String, platform: String, serial: String, sizeLabel: String): String {
        val safeTitle = title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").take(34)
        val accent = when (platform) {
            "PS2", "PS2-PACK" -> "#00A3FF"
            "PSP" -> "#00F5D4"
            "PS1" -> "#FF4D6D"
            "HTML5" -> "#A855F7"
            else -> "#38BDF8"
        }
        return """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 360">
              <defs>
                <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
                  <stop offset="0%" stop-color="#050B18"/>
                  <stop offset="100%" stop-color="#0F1F3D"/>
                </linearGradient>
              </defs>
              <rect width="640" height="360" rx="20" fill="url(#bg)"/>
              <rect x="14" y="14" width="612" height="332" rx="14" fill="none" stroke="$accent" stroke-width="3" opacity="0.85"/>
              <rect x="34" y="34" width="140" height="36" rx="18" fill="$accent"/>
              <text x="104" y="58" text-anchor="middle" fill="#04101F" font-family="sans-serif" font-size="18" font-weight="bold">$platform</text>
              <text x="600" y="58" text-anchor="end" fill="#94A3B8" font-family="monospace" font-size="15">$serial</text>
              <text x="34" y="195" fill="#F8FAFC" font-family="sans-serif" font-size="30" font-weight="bold">$safeTitle</text>
              <text x="34" y="236" fill="$accent" font-family="sans-serif" font-size="17">DADOS GAMES • BINÁRIO WAL • TV LIGHT STREAM</text>
              <text x="34" y="318" fill="#CBD5E1" font-family="monospace" font-size="16">TAMANHO: $sizeLabel  |  ZERO-COPY RANGE 206</text>
            </svg>
        """.trimIndent()
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / 1_073_741_824.0
        if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
        val mb = bytes / 1_048_576.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
