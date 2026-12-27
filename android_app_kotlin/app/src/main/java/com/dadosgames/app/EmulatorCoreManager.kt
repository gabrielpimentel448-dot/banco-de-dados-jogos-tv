package com.dadosgames.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StrictMode
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

object EmulatorCoreManager {

    enum class PerfProfile(
        val id: String,
        val label: String,
        val width: Int,
        val height: Int,
        val jpegQuality: Int,
        val minFrameMs: Long,
        val renderer: String,
        val adaptive: Boolean
    ) {
        AUTO("auto", "🧠 Auto Adaptativo (Recomendado)", 960, 540, 66, 33L, "Vulkan", true),
        TURBO("turbo", "🚀 Turbo (TV Leve / Baixa Latência)", 960, 540, 56, 33L, "Vulkan", false),
        BALANCED("balanced", "⚖️ Equilibrado (HD 720p)", 1280, 720, 68, 38L, "Vulkan", false),
        QUALITY("quality", "✨ Qualidade Máxima (HD Nitidez)", 1280, 720, 82, 42L, "Vulkan/OpenGL", false);

        companion object {
            fun fromId(id: String?): PerfProfile =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }

    data class EmulatorApp(
        val id: String,
        val label: String,
        val platform: String,
        val packages: List<String>,
        val recommendedFormats: String
    )

    data class DetectedGame(
        val file: File,
        val platform: String,
        val formatTag: String,
        val sizeMb: Double,
        val bestEngine: String,
        val readinessBadge: String,
        val tip: String
    )

    private const val PREFS_NAME = "dg_emulator_v5_prefs"
    private const val KEY_PROFILE = "stream_perf_profile"

    val SUPPORTED_EXTS = setOf(
        "iso", "chd", "cso", "zso", "bin", "cue", "img", "mdf", "nrg", "pbp", "ecm",
        "zip", "7z", "rar",
        "sfc", "smc", "nes", "gba", "gbc", "gb", "nds", "n64", "z64", "v64",
        "md", "gen", "sms", "gg", "pce", "html"
    )

    val KNOWN_EMULATORS = listOf(
        EmulatorApp(
            id = "ps2",
            label = "PS2 (NetherSX2 / AetherSX2)",
            platform = "PS2",
            packages = listOf("xyz.aethersx2.android", "com.aethersx2.android", "net.pcsx2.android", "xyz.nethersx2.android"),
            recommendedFormats = ".chd, .iso"
        ),
        EmulatorApp(
            id = "psp",
            label = "PSP (PPSSPP / Gold)",
            platform = "PSP",
            packages = listOf("org.ppsspp.ppssppgold", "org.ppsspp.ppsspp"),
            recommendedFormats = ".cso, .iso, .pbp"
        ),
        EmulatorApp(
            id = "ps1",
            label = "PS1 (DuckStation / ePSXe / FPse)",
            platform = "PS1",
            packages = listOf("com.github.stenzek.duckstation", "com.epsxe.ePSXe", "com.emulator.fpse"),
            recommendedFormats = ".chd, .pbp, .cue/.bin"
        ),
        EmulatorApp(
            id = "retro",
            label = "Multi-Core (RetroArch / Lemuroid)",
            platform = "RETRO",
            packages = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32", "com.swordfish.lemuroid"),
            recommendedFormats = ".sfc, .nes, .gba, .n64, .nds, .md, .zip"
        )
    )

    fun getCoresDir(context: Context): File = File(context.filesDir, "emulator_cores").apply { mkdirs() }
    fun getBiosDir(context: Context): File = File(context.filesDir, "emulator_bios").apply { mkdirs() }
    fun getConfigDir(context: Context): File = File(context.filesDir, "emulator_configs").apply { mkdirs() }

    fun getProfile(context: Context): PerfProfile =
        PerfProfile.fromId(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_PROFILE, PerfProfile.AUTO.id))

    fun setProfile(context: Context, profile: PerfProfile) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_PROFILE, profile.id).apply()
        writePresetsFile(context, profile)
        ScreenBroadcastService.applyProfile(profile)
    }

    fun writePresetsFile(context: Context, profile: PerfProfile) {
        try {
            val backend = EmulatorCompatConfig.getVideoBackend(context)
            val presets = JSONObject().apply {
                put("version", "ALLINONE_V5")
                put("active_profile", profile.id)
                put("video_backend", backend)
                put("adaptive", profile.adaptive)
                put("config", EmulatorCompatConfig.toJson(context))
                put("updated_at", System.currentTimeMillis())
                put("ps2", JSONObject().apply {
                    put("backend", backend)
                    put("resolution_scale", if (profile == PerfProfile.QUALITY) "1.5x" else "1.0x")
                    put("ee_cycle_rate", if (profile == PerfProfile.TURBO) "75%" else "100%")
                    put("ee_cycle_skip", if (profile == PerfProfile.TURBO) "1" else "0")
                    put("mtvu", true); put("fast_boot", true)
                })
                put("psp", JSONObject().apply {
                    put("backend", backend)
                    put("resolution_scale", if (profile == PerfProfile.QUALITY) "3x" else "2x")
                    put("hardware_transform", true); put("vertex_cache", true)
                    put("frameskip", if (profile == PerfProfile.TURBO) 1 else 0)
                    put("audio_latency", "low")
                })
                put("ps1", JSONObject().apply {
                    put("backend", backend)
                    put("resolution_scale", if (profile == PerfProfile.QUALITY) "3x" else "2x")
                    put("pgxp_geometry", true); put("fast_boot", true)
                })
                put("retro", JSONObject().apply {
                    put("threaded_video", true); put("audio_sync", true); put("rewind", false)
                })
            }
            File(getConfigDir(context), "v5_presets.json").writeText(presets.toString(2))
        } catch (_: Exception) {
        }
    }

    fun detectFormatByMagic(file: File): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        try {
            val size = file.length()
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(minOf(64L, size).toInt())
                if (head.isNotEmpty()) {
                    raf.seek(0); raf.readFully(head)
                    val hAscii = String(head, Charsets.ISO_8859_1)
                    when {
                        hAscii.startsWith("CISO") -> return "CSO-PSP"
                        hAscii.startsWith("ZISO") -> return "ZSO-PSP"
                        hAscii.startsWith("MComprHD") -> return "CHD"
                        hAscii.startsWith("\u0000PBP") -> return "PBP-EBOOT"
                        hAscii.startsWith("NES\u001a") -> return "NES-ROM"
                        hAscii.startsWith("PK\u0003\u0004") -> return "ZIP-ARCHIVE"
                        head.size >= 6 && head[0] == 0x37.toByte() && head[1] == 0x7A.toByte() -> return "7Z-ARCHIVE"
                        hAscii.startsWith("Rar!") -> return "RAR-ARCHIVE"
                    }
                }
                if (size > 0x8008L) {
                    val pvd = ByteArray(6)
                    raf.seek(0x8001L); raf.readFully(pvd)
                    if (String(pvd, 0, 5, Charsets.ISO_8859_1) == "CD001") return "ISO-9660"
                }
            }
        } catch (_: Exception) {
        }
        return ext.uppercase(Locale.ROOT)
    }

    fun detectPlatformForFile(file: File): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        val up = file.name.uppercase(Locale.ROOT)
        val size = file.length()
        val magic = detectFormatByMagic(file)
        return when {
            magic in setOf("CSO-PSP", "ZSO-PSP") || up.contains("PSP") -> "PSP"
            magic == "PBP-EBOOT" || up.contains("PS1") || up.contains("PSX") -> "PS1"
            up.contains("PS2") || (magic in setOf("ISO-9660", "CHD") && size > 750_000_000L) -> "PS2"
            magic in setOf("ISO-9660", "CHD") && size <= 750_000_000L -> "PS1"
            ext in setOf("cso", "zso") -> "PSP"
            ext in setOf("pbp", "cue") -> "PS1"
            ext in setOf("sfc", "smc", "nes", "gba", "gbc", "gb", "nds", "n64", "z64", "v64", "md", "gen", "sms", "gg", "pce") -> "RETRO"
            ext in setOf("zip", "7z", "rar") -> if (size > 1_000_000_000L) "PS2" else "RETRO"
            else -> "RETRO"
        }
    }

    fun scanLibraryGames(context: Context): List<DetectedGame> {
        val roots = listOfNotNull(
            context.filesDir,
            context.getExternalFilesDir(null),
            File(Environment.getExternalStorageDirectory(), "Download"),
            File(Environment.getExternalStorageDirectory(), "Games"),
            File(Environment.getExternalStorageDirectory(), "DadosGames"),
            File(Environment.getExternalStorageDirectory(), "ROMs"),
            File(Environment.getExternalStorageDirectory(), "PSP/GAME")
        ).distinctBy { it.absolutePath }

        val files = mutableListOf<File>()
        for (r in roots) if (r.exists() && r.isDirectory) collectGames(r, 0, files)

        return files.distinctBy { it.absolutePath }
            .sortedByDescending { it.length() }
            .take(80)
            .map { f ->
                val plat = detectPlatformForFile(f)
                val magic = detectFormatByMagic(f)
                val emuId = when (plat) { "PS2" -> "ps2"; "PSP" -> "psp"; "PS1" -> "ps1"; else -> "retro" }
                val emu = KNOWN_EMULATORS.first { it.id == emuId }
                val hasEmu = findBestInstalledPackage(context, emu) != null
                val isCompressedHeavy = magic in setOf("ZIP-ARCHIVE", "7Z-ARCHIVE", "RAR-ARCHIVE") && plat in setOf("PS2", "PSP", "PS1")
                val badge = when { !hasEmu -> "🔴"; isCompressedHeavy -> "🟡"; else -> "🟢" }
                val tip = when {
                    !hasEmu -> "Instale ${emu.label}"
                    isCompressedHeavy -> "Extraia para ${emu.recommendedFormats}"
                    else -> "Pronto (${emu.recommendedFormats})"
                }
                DetectedGame(f, plat, magic, f.length() / 1_048_576.0, emu.label, badge, tip)
            }
    }

    private fun collectGames(dir: File, depth: Int, out: MutableList<File>) {
        if (depth > 3) return
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".") && f.name != "Android") collectGames(f, depth + 1, out)
            } else if (f.isFile && f.length() > 16384L && f.extension.lowercase(Locale.ROOT) in SUPPORTED_EXTS) {
                out.add(f)
            }
        }
    }

    fun isPackageInstalled(context: Context, pkg: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(pkg, 0)
        }
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun findBestInstalledPackage(context: Context, emu: EmulatorApp): String? {
        val pref = EmulatorCompatConfig.getPreferredPkg(context, emu.id)
        if (pref.isNotBlank() && isPackageInstalled(context, pref)) return pref
        return emu.packages.firstOrNull { isPackageInstalled(context, it) }
    }

    fun getStatusJson(context: Context): JSONObject {
        val arr = JSONArray()
        for (emu in KNOWN_EMULATORS) {
            val pkg = findBestInstalledPackage(context, emu)
            arr.put(JSONObject().apply {
                put("id", emu.id); put("label", emu.label); put("platform", emu.platform)
                put("installed", pkg != null); put("package", pkg ?: ""); put("formats", emu.recommendedFormats)
            })
        }
        return JSONObject().apply {
            put("version", "ALLINONE_V5")
            put("emulators", arr)
            put("profile", getProfile(context).id)
            put("config", EmulatorCompatConfig.toJson(context))
            put("supported_formats_count", SUPPORTED_EXTS.size)
            put("screen_stream_running", ScreenBroadcastService.isRunning)
            put("screen_stream_port", EmulatorCompatConfig.getStreamPort(context))
        }
    }

    fun launchEmulatorApp(activity: Activity, platformId: String): Boolean {
        val target = KNOWN_EMULATORS.firstOrNull { it.id.equals(platformId, true) || it.platform.equals(platformId, true) } ?: return false
        val pkg = findBestInstalledPackage(activity, target)
        if (pkg == null) {
            Toast.makeText(activity, "${target.label} não está instalado neste celular.", Toast.LENGTH_LONG).show()
            return false
        }
        return try {
            val launch = activity.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); activity.startActivity(launch); true } else false
        } catch (e: Exception) {
            Toast.makeText(activity, "Erro ao abrir ${target.label}: ${e.message}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun launchGameFile(activity: Activity, file: File): JSONObject {
        val platform = detectPlatformForFile(file)
        val format = detectFormatByMagic(file)
        val preferred = when (platform) { "PS2" -> listOf("ps2", "retro"); "PSP" -> listOf("psp", "retro"); "PS1" -> listOf("ps1", "retro"); else -> listOf("retro", "ps1", "psp") }

        if (EmulatorCompatConfig.isSafeUriEnabled(activity)) {
            try { StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build()) } catch (_: Exception) {}
        }

        for (id in preferred) {
            val emu = KNOWN_EMULATORS.firstOrNull { it.id == id } ?: continue
            val pkg = findBestInstalledPackage(activity, emu) ?: continue
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setPackage(pkg)
                    setDataAndType(Uri.fromFile(file), "*/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    when {
                        pkg.contains("ppsspp") -> putExtra("org.ppsspp.ppsspp.Shortcuts", file.absolutePath)
                        pkg.contains("duckstation") -> putExtra("bootPath", file.absolutePath)
                        pkg.contains("retroarch") -> putExtra("ROM", file.absolutePath)
                        pkg.contains("aethersx2") || pkg.contains("nethersx2") || pkg.contains("pcsx2") -> putExtra("bootPath", file.absolutePath)
                    }
                }
                activity.startActivity(intent)
                return JSONObject().apply {
                    put("launched", true); put("platform", platform); put("format", format)
                    put("emulator", emu.label); put("package", pkg)
                    put("screen_stream_port", EmulatorCompatConfig.getStreamPort(activity))
                }
            } catch (_: Exception) {
                if (launchEmulatorApp(activity, id)) {
                    return JSONObject().apply { put("launched", true); put("platform", platform); put("format", format); put("emulator", emu.label); put("fallback_home", true) }
                }
            }
        }
        return JSONObject().apply { put("launched", false); put("platform", platform); put("format", format); put("reason", "Nenhum emulador instalado para $platform") }
    }
}
