package com.dadosgames.app
import android.content.Context
import org.json.JSONObject

data class GraphicsProfile(
    val presetName: String, val emulatorCore: String, val resolution: String,
    val targetFps: Int, val codec: String, val vpuProfile: String, val upscaling: String
)

object GraphicsProfileStore {
    private const val PREFS = "dados_games_gfx_profile"
    val presets: List<GraphicsProfile> = listOf(
        GraphicsProfile("PS5 • Balanced (1080p60)", "shadPS4", "1080p", 60, "CODEC_ZSTD_FULL", "tv_bridge", "FSR_BALANCED"),
        GraphicsProfile("PS5 • Quality (4K30)", "shadPS4", "2160p", 30, "CODEC_ZSTD_FULL", "linux_mint", "FSR_QUALITY"),
        GraphicsProfile("PS4/PS5 • Fast Stream (720p60)", "shadPS4", "720p", 60, "CODEC_LZ4_XOR", "termux", "FSR_PERF"),
        GraphicsProfile("PS2/PSP • Android Mobile", "PPSSPP/NetherSX2", "1080p", 60, "CODEC_LZ4_XOR", "termux", "BILINEAR_2X"),
        GraphicsProfile("Web/HTML5 • Zero-Lag", "WEB_HTML5", "1080p", 60, "CODEC_RAW", "auto", "NONE")
    )
    fun load(c: Context): GraphicsProfile = presets[c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("preset_idx", 0).coerceIn(0, presets.lastIndex)]
    fun saveIndex(c: Context, i: Int): GraphicsProfile {
        val safe = i.coerceIn(0, presets.lastIndex)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("preset_idx", safe).apply()
        return presets[safe]
    }
    fun toJson(c: Context): JSONObject {
        val g = load(c)
        return JSONObject().put("presetName", g.presetName).put("emulatorCore", g.emulatorCore)
            .put("quality", "${g.resolution}${g.targetFps}").put("resolution", g.resolution)
            .put("targetFps", g.targetFps).put("codec", g.codec).put("vpuProfile", g.vpuProfile)
            .put("upscaling", g.upscaling).put("aetherForce", "v5").put("token", DadosGamesServerService.AUTH_TOKEN)
    }
}
