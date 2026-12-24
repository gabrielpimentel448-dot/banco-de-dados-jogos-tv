package com.dadosgames.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var countText: TextView
    private lateinit var gamesContainer: LinearLayout
    private var netCb: ConnectivityManager.NetworkCallback? = null

    private val pickGamesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        var added = 0
        for (uri in uris) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            GameCatalogStore.addFromUri(this, uri)
            added++
        }
        Toast.makeText(this, "$added jogo(s) salvo(s) e enviados para a Smart TV!", Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DadosGamesServerService.start(this)
        setContentView(buildMainScreen())
        netCb = AutoWifiNetworkEngine.registerAutoWatcher(this) { runOnUiThread { refreshUi() } }
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    override fun onDestroy() {
        AutoWifiNetworkEngine.unregisterAutoWatcher(this, netCb)
        super.onDestroy()
    }

    private fun buildMainScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0A1020"))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 56, 40, 56)
        }
        root.addView(TextView(this).apply {
            text = "Dados Games v1.0"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        })
        root.addView(TextView(this).apply {
            text = "Conexão Wi-Fi & Internet Automática • Smart TV Philco 40\""
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 6, 0, 22)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111B33"))
            setPadding(30, 26, 30, 26)
        }
        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(6f, 1.15f)
        }
        card.addView(statusText)
        root.addView(card)
        root.addView(TextView(this).apply { text = ""; textSize = 8f })

        root.addView(Button(this).apply {
            text = "+ CARREGAR ARQUIVO(S) DE JOGO"
            setBackgroundColor(Color.parseColor("#0284C7"))
            setTextColor(Color.WHITE)
            setPadding(24, 24, 24, 24)
            setOnClickListener { pickGamesLauncher.launch(arrayOf("*/*")) }
        })

        countText = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 24, 0, 12)
        }
        root.addView(countText)

        gamesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(gamesContainer)
        scroll.addView(root)
        return scroll
    }

    private fun refreshUi() {
        val st = AutoWifiNetworkEngine.getStatus(this)
        val inet = if (st.hasInternet) "Online" else "Rede Local"
        statusText.text = buildString {
            append(if (st.connected) "● ${st.transport} CONECTADO ($inet)" else "○ AGUARDANDO WI-FI")
            append("\nIP automático do celular: ${st.ipAddress}:${DadosGamesServerService.HTTP_WS_PORT}")
            append("\nPareamento automático com a TV Philco ativo (sem digitar IP)")
        }

        val games = GameCatalogStore.listGames(this)
        countText.text = "Jogos prontos para a TV (${games.size})"
        gamesContainer.removeAllViews()

        if (games.isEmpty()) {
            gamesContainer.addView(TextView(this).apply {
                text = "Toque em \"+ CARREGAR ARQUIVO(S) DE JOGO\" para escolher jogos do celular. A Smart TV Philco recebe a lista automaticamente."
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                setBackgroundColor(Color.parseColor("#111B33"))
                setPadding(26, 26, 26, 26)
            })
            return
        }

        for (g in games) {
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#111B33"))
                setPadding(24, 18, 18, 18)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = g.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            info.addView(TextView(this).apply {
                text = "${g.platform} • ${GameCatalogStore.formatSize(g.sizeBytes)}"
                textSize = 12f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, 4, 0, 0)
            })
            itemRow.addView(info)
            itemRow.addView(Button(this).apply {
                text = "X"
                setBackgroundColor(Color.parseColor("#7F1D1D"))
                setTextColor(Color.WHITE)
                setOnClickListener {
                    GameCatalogStore.removeById(this@MainActivity, g.id)
                    refreshUi()
                }
            })
            gamesContainer.addView(itemRow)
        }
    }
}
