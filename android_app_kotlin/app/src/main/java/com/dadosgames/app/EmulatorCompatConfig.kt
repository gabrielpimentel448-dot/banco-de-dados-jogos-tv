package com.dadosgames.app

import android.content.Context
import org.json.JSONObject

object EmulatorCompatConfig {

    private const val PREFS = "dg_emu_v5"
    private const val KEY_RENDERER = "video_backend"
    private const val KEY_PORT = "stream_port"
    private const val KEY_PS2_PKG = "pref_ps2_pkg"
    private const val KEY_PSP_PKG = "pref_psp_pkg"
    private const val KEY_PS1_PKG = "pref_ps1_pkg"
    private const val KEY_RETRO_PKG = "pref_retro_pkg"
    private const val KEY_SAFE_URI = "safe_uri_mode"

    fun getVideoBackend(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RENDERER, "Vulkan") ?: "Vulkan"

    fun setVideoBackend(context: Context, backend: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_RENDERER, backend).apply()
    }

    fun getStreamPort(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_PORT, 8768)

    fun setStreamPort(context: Context, port: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_PORT, port.coerceIn(1024, 65535)).apply()
    }

    fun getPreferredPkg(context: Context, platformId: String): String {
        val key = when (platformId.lowercase()) {
            "ps2" -> KEY_PS2_PKG
            "psp" -> KEY_PSP_PKG
            "ps1" -> KEY_PS1_PKG
            else -> KEY_RETRO_PKG
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key, "") ?: ""
    }

    fun setPreferredPkg(context: Context, platformId: String, pkg: String) {
        val key = when (platformId.lowercase()) {
            "ps2" -> KEY_PS2_PKG
            "psp" -> KEY_PSP_PKG
            "ps1" -> KEY_PS1_PKG
            else -> KEY_RETRO_PKG
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(key, pkg).apply()
    }

    fun isSafeUriEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SAFE_URI, true)

    fun toJson(context: Context): JSONObject = JSONObject().apply {
        put("video_backend", getVideoBackend(context))
        put("stream_port", getStreamPort(context))
        put("safe_uri_mode", isSafeUriEnabled(context))
        put("pref_ps2_pkg", getPreferredPkg(context, "ps2"))
        put("pref_psp_pkg", getPreferredPkg(context, "psp"))
        put("pref_ps1_pkg", getPreferredPkg(context, "ps1"))
        put("pref_retro_pkg", getPreferredPkg(context, "retro"))
    }
}
