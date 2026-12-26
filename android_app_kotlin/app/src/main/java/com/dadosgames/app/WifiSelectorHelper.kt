package com.dadosgames.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

object WifiSelectorHelper {

    private const val REQ_WIFI_LOC = 9041

    fun showWifiDialog(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val granted = activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                activity.requestPermissions(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ),
                    REQ_WIFI_LOC
                )
                Toast.makeText(
                    activity,
                    "Permita a Localização para listar redes Wi-Fi ou abra o Painel Wi-Fi.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        try {
            @Suppress("DEPRECATION")
            wifiManager.startScan()
        } catch (_: Exception) {
        }

        val results = try {
            wifiManager.scanResults
                ?.filter { !it.SSID.isNullOrBlank() }
                ?.groupBy { it.SSID }
                ?.mapValues { entry -> entry.value.maxByOrNull { it.level }!! }
                ?.values
                ?.sortedByDescending { it.level }
                ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }

        if (results.isEmpty()) {
            AlertDialog.Builder(activity)
                .setTitle("Wi-Fi — Dados Games")
                .setMessage("Nenhuma rede listada ainda. Verifique se o Wi-Fi e a Localização estão ativados ou use o Painel Wi-Fi do Android.")
                .setPositiveButton("Painel Wi-Fi do Android") { _, _ -> openSystemWifiPanel(activity) }
                .setNeutralButton("Tentar novamente") { _, _ -> showWifiDialog(activity) }
                .setNegativeButton("Fechar", null)
                .show()
            return
        }

        val labels = results.map { sr ->
            val pct = WifiManager.calculateSignalLevel(sr.level, 100)
            val lock = if (sr.capabilities.contains("WPA") || sr.capabilities.contains("WEP")) "🔒" else "🔓"
            "📶 ${sr.SSID}  ($pct%) $lock"
        }.toTypedArray()

        AlertDialog.Builder(activity)
            .setTitle("Selecionar Rede Wi-Fi")
            .setItems(labels) { _, which ->
                val chosen = results[which]
                val secured = chosen.capabilities.contains("WPA") || chosen.capabilities.contains("WEP")
                promptPasswordAndConnect(activity, wifiManager, chosen.SSID, secured)
            }
            .setPositiveButton("Painel Wi-Fi do Android") { _, _ -> openSystemWifiPanel(activity) }
            .setNeutralButton("Atualizar") { _, _ -> showWifiDialog(activity) }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun promptPasswordAndConnect(
        activity: Activity,
        wifiManager: WifiManager,
        ssid: String,
        secured: Boolean
    ) {
        if (!secured) {
            connectToNetwork(activity, wifiManager, ssid, "")
            return
        }

        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val input = EditText(activity).apply {
            hint = "Digite a senha do Wi-Fi"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(input)

        AlertDialog.Builder(activity)
            .setTitle("Conectar em $ssid")
            .setView(layout)
            .setPositiveButton("Conectar") { _, _ ->
                val pass = input.text.toString()
                connectToNetwork(activity, wifiManager, ssid, pass)
            }
            .setNeutralButton("Painel Wi-Fi") { _, _ -> openSystemWifiPanel(activity) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun connectToNetwork(
        activity: Activity,
        wifiManager: WifiManager,
        ssid: String,
        password: String
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val builder = WifiNetworkSuggestion.Builder().setSsid(ssid)
                if (password.isNotEmpty()) {
                    builder.setWpa2Passphrase(password)
                }
                val status = wifiManager.addNetworkSuggestions(listOf(builder.build()))
                if (status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS ||
                    status == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE
                ) {
                    Toast.makeText(
                        activity,
                        "Rede '$ssid' enviada ao Android! Confirme no Painel Wi-Fi se necessário.",
                        Toast.LENGTH_LONG
                    ).show()
                    openSystemWifiPanel(activity)
                } else {
                    Toast.makeText(activity, "Abra o Painel Wi-Fi para concluir ($status).", Toast.LENGTH_SHORT).show()
                    openSystemWifiPanel(activity)
                }
            } else {
                @Suppress("DEPRECATION")
                val cfg = WifiConfiguration().apply {
                    SSID = "\"$ssid\""
                    if (password.isNotEmpty()) {
                        preSharedKey = "\"$password\""
                    } else {
                        allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                    }
                }
                @Suppress("DEPRECATION")
                val netId = wifiManager.addNetwork(cfg)
                @Suppress("DEPRECATION")
                if (netId != -1) {
                    wifiManager.disconnect()
                    wifiManager.enableNetwork(netId, true)
                    wifiManager.reconnect()
                    Toast.makeText(activity, "Conectando em $ssid...", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(activity, "Erro Wi-Fi: ${e.message}", Toast.LENGTH_SHORT).show()
            openSystemWifiPanel(activity)
        }
    }

    fun openSystemWifiPanel(activity: Activity) {
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }
            activity.startActivity(intent)
        } catch (_: Exception) {
            activity.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
    }
}
