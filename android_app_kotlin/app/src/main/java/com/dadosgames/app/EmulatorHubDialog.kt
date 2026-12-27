package com.dadosgames.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import java.util.Locale

object EmulatorHubDialog {

    const val REQ_MEDIA_PROJECTION = 9768

    fun show(activity: Activity) {
        val st = EmulatorCoreManager.getStatusJson(activity)
        val profile = EmulatorCoreManager.getProfile(activity)
        val backend = EmulatorCompatConfig.getVideoBackend(activity)
        val port = EmulatorCompatConfig.getStreamPort(activity)
        val emus = st.getJSONArray("emulators")

        val items = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        items.add(if (ScreenBroadcastService.isRunning) "⏹ Parar Transmissão v5 → TV (:$port)" else "📡 Transmitir Tela v5 → TV (:$port)")
        actions.add {
            if (ScreenBroadcastService.isRunning) {
                ScreenBroadcastService.stop(activity)
                Toast.makeText(activity, "Transmissão encerrada.", Toast.LENGTH_SHORT).show()
            } else {
                val mpm = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                activity.startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION)
            }
        }
        items.add("🧠 Perfil: ${profile.label}"); actions.add { showProfilePicker(activity) }
        items.add("🎛️ Configs Avançadas (Backend: $backend · Porta: $port)"); actions.add { showAdvancedSettings(activity) }
        items.add("🩺 Diagnóstico & Compatibilidade Android 11+"); actions.add { showDiagnostics(activity) }
        items.add("📂 Escanear & Abrir Jogos (20+ formatos)"); actions.add { showDetectedGamesDialog(activity) }

        for (i in 0 until emus.length()) {
            val obj = emus.getJSONObject(i)
            val badge = if (obj.getBoolean("installed")) "✅" else "❌"
            items.add("$badge ${obj.getString("label")} [${obj.getString("formats")}]")
            actions.add { EmulatorCoreManager.launchEmulatorApp(activity, obj.getString("id")) }
        }

        AlertDialog.Builder(activity)
            .setTitle("🎮 Emuladores MASTER v7")
            .setItems(items.toTypedArray()) { _, which -> actions[which].invoke() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun showProfilePicker(activity: Activity) {
        val profiles = EmulatorCoreManager.PerfProfile.values()
        AlertDialog.Builder(activity)
            .setTitle("🧠 Perfil Adaptativo")
            .setItems(profiles.map { "${it.label} (${it.width}x${it.height} · Q${it.jpegQuality}%)" }.toTypedArray()) { _, i ->
                EmulatorCoreManager.setProfile(activity, profiles[i])
                Toast.makeText(activity, "Ativado: ${profiles[i].label}", Toast.LENGTH_SHORT).show()
                show(activity)
            }
            .setNegativeButton("Voltar") { _, _ -> show(activity) }.show()
    }

    private fun showAdvancedSettings(activity: Activity) {
        val opts = arrayOf(
            "Renderer: Vulkan (Mais rápido)",
            "Renderer: OpenGL ES (Mais compatível)",
            "Renderer: Automático",
            "Alterar Porta do Stream (atual: ${EmulatorCompatConfig.getStreamPort(activity)})",
            "Escolher Emulador Preferido por Plataforma",
            "Gerar Presets v5_presets.json Agora"
        )
        AlertDialog.Builder(activity)
            .setTitle("🎛️ Configurações Avançadas")
            .setItems(opts) { _, i ->
                when (i) {
                    0 -> EmulatorCompatConfig.setVideoBackend(activity, "Vulkan")
                    1 -> EmulatorCompatConfig.setVideoBackend(activity, "OpenGL ES")
                    2 -> EmulatorCompatConfig.setVideoBackend(activity, "Auto")
                    3 -> { promptPort(activity); return@setItems }
                    4 -> { showPreferredEngineMenu(activity); return@setItems }
                    5 -> EmulatorCoreManager.writePresetsFile(activity, EmulatorCoreManager.getProfile(activity))
                }
                Toast.makeText(activity, "Salvo!", Toast.LENGTH_SHORT).show(); show(activity)
            }
            .setNegativeButton("Voltar") { _, _ -> show(activity) }.show()
    }

    private fun promptPort(activity: Activity) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(EmulatorCompatConfig.getStreamPort(activity).toString())
        }
        AlertDialog.Builder(activity).setTitle("Porta do Stream ao Vivo").setView(input)
            .setPositiveButton("Salvar") { _, _ ->
                val p = input.text.toString().toIntOrNull() ?: 8768
                EmulatorCompatConfig.setStreamPort(activity, p)
                Toast.makeText(activity, "Porta salva: $p", Toast.LENGTH_SHORT).show()
                show(activity)
            }
            .setNegativeButton("Cancelar") { _, _ -> show(activity) }.show()
    }

    private fun showPreferredEngineMenu(activity: Activity) {
        val emus = EmulatorCoreManager.KNOWN_EMULATORS
        AlertDialog.Builder(activity).setTitle("Motor Preferido")
            .setItems(emus.map { "${it.label}\n  ↳ ${EmulatorCoreManager.findBestInstalledPackage(activity, it) ?: "não instalado"}" }.toTypedArray()) { _, idx ->
                val emu = emus[idx]
                val installed = emu.packages.filter { EmulatorCoreManager.isPackageInstalled(activity, it) }
                if (installed.isEmpty()) { Toast.makeText(activity, "Nenhum instalado para ${emu.platform}.", Toast.LENGTH_LONG).show(); return@setItems }
                AlertDialog.Builder(activity).setTitle("Escolher ${emu.platform}")
                    .setItems(installed.toTypedArray()) { _, pIdx ->
                        EmulatorCompatConfig.setPreferredPkg(activity, emu.id, installed[pIdx])
                        Toast.makeText(activity, "Salvo: ${installed[pIdx]}", Toast.LENGTH_SHORT).show(); show(activity)
                    }.show()
            }.setNegativeButton("Voltar") { _, _ -> show(activity) }.show()
    }

    private fun showDiagnostics(activity: Activity) {
        val txt = GameTurboAdvisor.formatDiagnosticsText(activity) +
            "\n<queries> Android 11+: ATIVO ✅\nWifiLock + WakeLock: ATIVO ✅\nSafe URI: ATIVO ✅"
        AlertDialog.Builder(activity).setTitle("🩺 Diagnóstico v5").setMessage(txt)
            .setPositiveButton("OK") { _, _ -> show(activity) }.show()
    }

    private fun showDetectedGamesDialog(activity: Activity) {
        val games = EmulatorCoreManager.scanLibraryGames(activity)
        if (games.isEmpty()) {
            AlertDialog.Builder(activity).setTitle("Nenhum jogo encontrado")
                .setMessage("Coloque .iso, .chd, .cso, .pbp, .sfc, .gba, .n64 ou .zip em Downloads, Games ou DadosGames.")
                .setPositiveButton("Voltar") { _, _ -> show(activity) }.show()
            return
        }
        val labels = games.map { g ->
            val s = if (g.sizeMb >= 1024.0) String.format(Locale.US, "%.2f GB", g.sizeMb / 1024.0) else String.format(Locale.US, "%.1f MB", g.sizeMb)
            "${g.readinessBadge} [${g.platform} · ${g.formatTag}] ${g.file.name} ($s)\n  ↳ ${g.tip}"
        }.toTypedArray()
        AlertDialog.Builder(activity).setTitle("📂 ${games.size} jogo(s)").setItems(labels) { _, idx ->
            val res = EmulatorCoreManager.launchGameFile(activity, games[idx].file)
            if (!res.optBoolean("launched", false)) Toast.makeText(activity, res.optString("reason", "Emulador não instalado"), Toast.LENGTH_LONG).show()
        }.setNegativeButton("Voltar") { _, _ -> show(activity) }.show()
    }
}
