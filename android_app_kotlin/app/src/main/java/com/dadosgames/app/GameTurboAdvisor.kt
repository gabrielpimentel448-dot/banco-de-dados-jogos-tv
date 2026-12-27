package com.dadosgames.app

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

object GameTurboAdvisor {

    private val PS2_BIOS_HINTS = listOf("scph-10000", "scph-39001", "scph-70012", "scph-77001", "scph-90001", "ps2-bios")
    private val PS1_BIOS_HINTS = listOf("scph1001", "scph5501", "scph5502", "scph5500", "scph7502", "psxonpsp660")

    fun buildDiagnostics(context: Context): JSONObject {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = (stat.availableBlocksLong * stat.blockSizeLong) / 1_073_741_824.0
        val biosFound = scanBiosFiles(context)
        val games = EmulatorCoreManager.scanLibraryGames(context)
        val report = JSONObject().apply {
            put("engine", "DadosGames_ALLINONE_V5")
            put("cpu_cores", Runtime.getRuntime().availableProcessors())
            put("ram_free_mb", mi.availMem / 1_048_576L)
            put("ram_total_mb", mi.totalMem / 1_048_576L)
            put("storage_free_gb", String.format(Locale.US, "%.2f", freeGb).toDouble())
            put("ps2_bios_found", JSONArray(biosFound.first))
            put("ps1_bios_found", JSONArray(biosFound.second))
            put("games_total", games.size)
            put("games_ready", games.count { it.readinessBadge == "🟢" })
            put("games_compressed_warn", games.count { it.readinessBadge == "🟡" })
            put("games_missing_emu", games.count { it.readinessBadge == "🔴" })
            put("profile_active", EmulatorCoreManager.getProfile(context).id)
            put("updated_at", System.currentTimeMillis())
        }
        try { File(EmulatorCoreManager.getConfigDir(context), "v5_diagnostics.json").writeText(report.toString(2)) } catch (_: Exception) {}
        return report
    }

    fun formatDiagnosticsText(context: Context): String {
        val d = buildDiagnostics(context)
        val ps2Bios = d.getJSONArray("ps2_bios_found").length()
        val ps1Bios = d.getJSONArray("ps1_bios_found").length()
        return buildString {
            appendLine("CPU: ${d.getInt("cpu_cores")} núcleos | RAM livre: ${d.getLong("ram_free_mb")} / ${d.getLong("ram_total_mb")} MB")
            appendLine("Espaço livre: ${d.getDouble("storage_free_gb")} GB | Perfil: ${d.getString("profile_active").uppercase(Locale.ROOT)}")
            appendLine("BIOS PS2: $ps2Bios" + if (ps2Bios == 0) " (configure no NetherSX2)" else " ✅")
            appendLine("BIOS PS1: $ps1Bios" + if (ps1Bios == 0) " (configure no DuckStation)" else " ✅")
            appendLine("PSP / Retrô: sem BIOS ✅")
            appendLine("Jogos: ${d.getInt("games_total")} (🟢 ${d.getInt("games_ready")} | 🟡 ${d.getInt("games_compressed_warn")} | 🔴 ${d.getInt("games_missing_emu")})")
        }
    }

    private fun scanBiosFiles(context: Context): Pair<List<String>, List<String>> {
        val dirs = listOfNotNull(
            EmulatorCoreManager.getBiosDir(context),
            File(Environment.getExternalStorageDirectory(), "Download"),
            File(Environment.getExternalStorageDirectory(), "Games"),
            File(Environment.getExternalStorageDirectory(), "DadosGames"),
            File(Environment.getExternalStorageDirectory(), "BIOS")
        )
        val ps2 = mutableListOf<String>()
        val ps1 = mutableListOf<String>()
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            for (f in dir.listFiles() ?: continue) {
                if (!f.isFile) continue
                val n = f.name.lowercase(Locale.ROOT)
                if (!n.endsWith(".bin") && !n.endsWith(".rom")) continue
                if (PS2_BIOS_HINTS.any { n.contains(it) }) ps2.add(f.name)
                if (PS1_BIOS_HINTS.any { n.contains(it) }) ps1.add(f.name)
            }
        }
        return Pair(ps2.distinct(), ps1.distinct())
    }
}
