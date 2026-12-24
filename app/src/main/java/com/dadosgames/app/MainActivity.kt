package com.dadosgames.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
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
    private lateinit var btnToggleServer: Button

    private val pickGamesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        var added = 0
        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            GameCatalogStore.addFromUri(this, uri)
            added++
        }
        Toast.makeText(this, "$added jogo(s) salvo(s) e sincronizado(s) para a TV!", Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DadosGamesServerService.start(this)
        setContentView(buildScreen())
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun buildScreen(): ScrollView {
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
            text = "Banco de Jogos Wi-Fi para Smart TV Philco 40\""
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 6, 0, 24)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111B33"))
            setPadding(32, 28, 32, 28)
        }
        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(6f, 1.15f)
        }
        card.addView(statusText)
        root.addView(card)
        root.addView(TextView(this).apply { text = ""; textSize = 6f })

        root.addView(Button(this).apply {
            text = "+ CARREGAR ARQUIVO(S) DE JOGO"
            setBackgroundColor(Color.parseColor("#0284C7"))
            setTextColor(Color.WHITE)
            setPadding(24, 24, 24, 24)
            setOnClickListener { pickGamesLauncher.launch(arrayOf("*/*")) }
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 24)
        }
        row.addView(Button(this).apply {
            text = "COPIAR URL TV"
            setBackgroundColor(Color.parseColor("#1E293B"))
            setTextColor(Color.parseColor("#38BDF8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 10 }
            setOnClickListener { copyServerUrl() }
        })
        btnToggleServer = Button(this).apply {
            text = "PARAR SERVIDOR"
            setBackgroundColor(Color.parseColor("#1E293B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 10 }
            setOnClickListener { toggleServer() }
        }
        row.addView(btnToggleServer)
        root.addView(row)

        countText = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 8, 0, 12)
        }
        root.addView(countText)

        gamesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(gamesContainer)
        scroll.addView(root)
        return scroll
    }

    private fun refreshUi() {
        val ip = NetworkUtils.getLocalWifiIp(this)
        val online = DadosGamesServerService.isRunning
        val baseUrl = "http://$ip:${DadosGamesServerService.HTTP_WS_PORT}"
        statusText.text = buildString {
            append(if (online) "● SERVIDOR ONLINE" else "○ SERVIDOR PARADO")
            append("\nURL para TV: $baseUrl")
            append("\nCatálogo Ao Vivo: $baseUrl/api/library")
            append("\nDescoberta automática UDP: porta ${DadosGamesServerService.DISCOVERY_UDP_PORT}")
        }
        btnToggleServer.text = if (online) "PARAR SERVIDOR" else "INICIAR SERVIDOR"

        val games = GameCatalogStore.listGames(this)
        countText.text = "Jogos salvos para a TV (${games.size})"
        gamesContainer.removeAllViews()

        if (games.isEmpty()) {
            gamesContainer.addView(TextView(this).apply {
                text = "Nenhum jogo carregado ainda.\nToque em \"+ CARREGAR ARQUIVO(S) DE JOGO\" para adicionar arquivos do celular — eles aparecerão automaticamente na lista do app da Smart TV."
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                setBackgroundColor(Color.parseColor("#111B33"))
                setPadding(28, 28, 28, 28)
            })
            return
        }

        for (g in games) {
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#111B33"))
                setPadding(24, 20, 20, 20)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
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
                text = "${g.platform} • ${GameCatalogStore.formatSize(g.sizeBytes)} • id: ${g.id}"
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

    private fun copyServerUrl() {
        val ip = NetworkUtils.getLocalWifiIp(this)
        val url = "http://$ip:${DadosGamesServerService.HTTP_WS_PORT}"
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("DadosGamesURL", url))
        Toast.makeText(this, "Copiado: $url", Toast.LENGTH_SHORT).show()
    }

    private fun toggleServer() {
        if (DadosGamesServerService.isRunning) DadosGamesServerService.stop(this)
        else DadosGamesServerService.start(this)
        statusText.postDelayed({ refreshUi() }, 350)
    }
}
