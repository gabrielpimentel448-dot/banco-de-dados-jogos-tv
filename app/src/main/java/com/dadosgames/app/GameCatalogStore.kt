package com.dadosgames.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class StoredGame(
    val id: String,
    val name: String,
    val uriString: String,
    val sizeBytes: Long,
    val platform: String,
    val addedAt: Long
)

object GameCatalogStore {
    private const val CATALOG_FILE = "games_catalog.json"
    private const val PREFS = "dados_games_meta"
    private const val KEY_VERSION = "catalog_version"

    private fun catalogFile(context: Context): File = File(context.filesDir, CATALOG_FILE)

    @Synchronized
    fun getVersion(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_VERSION, 1)

    @Synchronized
    private fun bumpVersion(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = prefs.getInt(KEY_VERSION, 1) + 1
        prefs.edit().putInt(KEY_VERSION, next).apply()
        return next
    }

    @Synchronized
    fun listGames(context: Context): List<StoredGame> {
        val file = catalogFile(context)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        StoredGame(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            uriString = o.getString("uri"),
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            platform = o.optString("platform", "PS4/PS5"),
                            addedAt = o.optLong("addedAt", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun getById(context: Context, id: String): StoredGame? =
        listGames(context).firstOrNull { it.id == id }

    @Synchronized
    fun addFromUri(context: Context, uri: Uri): StoredGame {
        var displayName = "jogo_${System.currentTimeMillis()}"
        var sizeBytes = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) displayName = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) sizeBytes = c.getLong(sizeIdx)
            }
        }

        val item = StoredGame(
            id = UUID.randomUUID().toString().substring(0, 8),
            name = displayName,
            uriString = uri.toString(),
            sizeBytes = sizeBytes,
            platform = detectPlatform(displayName),
            addedAt = System.currentTimeMillis()
        )
        val updated = listGames(context).toMutableList().apply {
            removeAll { it.uriString == item.uriString }
            add(0, item)
        }
        saveAll(context, updated)
        bumpVersion(context)
        return item
    }

    @Synchronized
    fun removeById(context: Context, id: String) {
        val updated = listGames(context).filterNot { it.id == id }
        saveAll(context, updated)
        bumpVersion(context)
    }

    private fun saveAll(context: Context, list: List<StoredGame>) {
        val arr = JSONArray()
        for (g in list) {
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("name", g.name)
                    .put("uri", g.uriString)
                    .put("sizeBytes", g.sizeBytes)
                    .put("platform", g.platform)
                    .put("addedAt", g.addedAt)
            )
        }
        catalogFile(context).writeText(arr.toString(2), Charsets.UTF_8)
    }

    /**
     * Contrato 100% compativel com LiveLibraryClient / TvGameItem do app Philco 40 PS5 GameHub TV:
     * - version (Int) -> dispara atualizacao ao vivo na TV (ver != lastVersion)
     * - games[] com: id, name, platform, sizeMb, sizeBytes, pcPath, url
     */
    fun toLibraryJson(context: Context): String {
        val ip = NetworkUtils.getLocalWifiIp(context)
        val port = DadosGamesServerService.HTTP_WS_PORT
        val list = listGames(context)
        val gamesArr = JSONArray()
        for (g in list) {
            val downloadUrl = "http://$ip:$port/api/games/${g.id}/download"
            val sizeMb = ((g.sizeBytes + 1048575L) / 1048576L).coerceAtLeast(1L)
            gamesArr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("name", g.name)
                    .put("platform", g.platform)
                    .put("sizeMb", sizeMb)
                    .put("sizeBytes", g.sizeBytes)
                    .put("pcPath", downloadUrl)
                    .put("url", downloadUrl)
                    .put("addedAt", g.addedAt)
                    .put("source", "phone_db")
            )
        }
        return JSONObject()
            .put("version", getVersion(context))
            .put("role", "phone_db")
            .put("count", list.size)
            .put("baseUrl", "http://$ip:$port")
            .put("games", gamesArr)
            .toString()
    }

    private fun detectPlatform(fileName: String): String {
        val low = fileName.lowercase()
        return when {
            low.endsWith(".pkg") || low.endsWith(".ps5") -> "PS4/PS5"
            low.endsWith(".iso") || low.endsWith(".chd") || low.endsWith(".cso") -> "PS2/PS3"
            low.endsWith(".bin") || low.endsWith(".cue") || low.endsWith(".pbp") -> "PS2/Retrô"
            low.endsWith(".sav") || low.endsWith(".save") -> "SAVE"
            else -> "PS3/PS4/PS5"
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "tamanho desconhecido"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0)
        else String.format("%.1f MB", mb)
    }
}
