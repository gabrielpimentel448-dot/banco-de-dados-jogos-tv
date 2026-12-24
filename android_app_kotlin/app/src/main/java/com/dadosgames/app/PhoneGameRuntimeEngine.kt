package com.dadosgames.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

enum class GameEngineType {
    WEB_HTML5,
    EMULATOR_ANDROID,
    REMOTE_STREAM_TV
}

data class ActiveRuntimeSession(
    val gameId: String,
    val name: String,
    val engine: GameEngineType,
    val targetPackage: String,
    val playUrl: String,
    val startedAt: Long
)

object PhoneGameRuntimeEngine {

    @Volatile
    private var activeSession: ActiveRuntimeSession? = null

    private val emulatorCandidates = mapOf(
        "PSP" to listOf("org.ppsspp.ppsspp", "org.ppsspp.ppssppgold", "com.retroarch"),
        "PS1" to listOf("com.github.stenzek.duckstation", "com.retroarch", "com.epsxe.ePSXe"),
        "PS2" to listOf("xyz.aethersx2.android", "com.nethersx2.android", "com.retroarch"),
        "RETRO" to listOf("com.retroarch.aarch64", "com.retroarch")
    )

    fun detectEngine(fileName: String): GameEngineType {
        val low = fileName.lowercase()
        return when {
            low.endsWith(".html") || low.endsWith(".htm") -> GameEngineType.WEB_HTML5
            low.endsWith(".cso") || low.endsWith(".chd") || low.endsWith(".pbp") ||
                low.endsWith(".iso") || low.endsWith(".bin") || low.endsWith(".cue") ||
                low.endsWith(".gba") || low.endsWith(".sfc") || low.endsWith(".smc") ||
                low.endsWith(".nes") || low.endsWith(".n64") || low.endsWith(".z64") -> GameEngineType.EMULATOR_ANDROID
            else -> GameEngineType.REMOTE_STREAM_TV
        }
    }

    private fun detectEmulatorGroup(fileName: String): String {
        val low = fileName.lowercase()
        return when {
            low.endsWith(".cso") || low.endsWith(".pbp") -> "PSP"
            low.endsWith(".cue") || low.endsWith(".bin") -> "PS1"
            low.endsWith(".iso") || low.endsWith(".chd") -> "PS2"
            else -> "RETRO"
        }
    }

    fun findInstalledEmulator(context: Context, fileName: String): String? {
        val pm = context.packageManager
        val group = detectEmulatorGroup(fileName)
        val ordered = (emulatorCandidates[group].orEmpty() + emulatorCandidates["RETRO"].orEmpty()).distinct()
        return ordered.firstOrNull { pkg ->
            try {
                pm.getLaunchIntentForPackage(pkg) != null
            } catch (_: Exception) {
                false
            }
        }
    }

    fun listInstalledEmulators(context: Context): JSONArray {
        val pm = context.packageManager
        val arr = JSONArray()
        emulatorCandidates.values.flatten().distinct().forEach { pkg ->
            val ok = try { pm.getLaunchIntentForPackage(pkg) != null } catch (_: Exception) { false }
            if (ok) arr.put(pkg)
        }
        return arr
    }

    fun launch(context: Context, gameId: String): JSONObject {
        val game = GameCatalogStore.getById(context, gameId)
            ?: return JSONObject().put("ok", false).put("error", "Jogo nao encontrado: $gameId")

        val ip = NetworkUtils.getLocalWifiIp(context)
        val port = DadosGamesServerService.HTTP_WS_PORT
        val engine = detectEngine(game.name)
        var targetPkg = ""
        var launchedLocal = false
        val playUrl = when (engine) {
            GameEngineType.WEB_HTML5 -> "http://$ip:$port/play/${game.id}"
            else -> "http://$ip:$port/api/games/${game.id}/stream"
        }

        if (engine == GameEngineType.EMULATOR_ANDROID) {
            val foundPkg = findInstalledEmulator(context, game.name)
            if (foundPkg != null) {
                targetPkg = foundPkg
                launchedLocal = try {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(game.uriString), "application/octet-stream")
                        setPackage(foundPkg)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }

        DadosGamesVpuProcessor.recordDispatch(engine.name)
        activeSession = ActiveRuntimeSession(
            gameId = game.id,
            name = game.name,
            engine = engine,
            targetPackage = targetPkg,
            playUrl = playUrl,
            startedAt = System.currentTimeMillis()
        )

        return JSONObject()
            .put("ok", true)
            .put("gameId", game.id)
            .put("name", game.name)
            .put("engine", engine.name)
            .put("emulatorPackage", targetPkg)
            .put("launchedOnPhone", launchedLocal)
            .put("playUrl", playUrl)
            .put("streamUrl", "http://$ip:$port/api/games/${game.id}/stream")
            .put("coverUrl", "http://$ip:$port/api/games/${game.id}/cover")
    }

    fun stop(): JSONObject {
        val prev = activeSession
        activeSession = null
        return JSONObject().put("ok", true).put("stoppedGameId", prev?.gameId ?: "")
    }

    fun statusJson(context: Context): String {
        val s = activeSession
        val root = JSONObject()
            .put("running", s != null)
            .put("installedEmulators", listInstalledEmulators(context))
        if (s != null) {
            root.put("gameId", s.gameId)
                .put("name", s.name)
                .put("engine", s.engine.name)
                .put("emulatorPackage", s.targetPackage)
                .put("playUrl", s.playUrl)
                .put("startedAt", s.startedAt)
        }
        return root.toString()
    }
}
