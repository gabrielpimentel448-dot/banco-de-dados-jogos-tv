package com.dadosgames.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

    private lateinit var netBadge: TextView
    private lateinit var statusText: TextView
    private lateinit var countText: TextView
    private lateinit var gamesContainer: LinearLayout
    private lateinit var filterRow: LinearLayout
    private var selectedFilter = "TODOS"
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

    private fun roundedBg(fillHex: String, radiusDp: Float, strokeHex: String? = null, strokePx: Int = 2): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) setStroke(strokePx, Color.parseColor(strokeHex))
        }
    }

    private fun gradientBtnBg(startHex: String, endHex: String, radiusDp: Float, strokeHex: String = "#38BDF8"): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))).apply {
            cornerRadius = radiusDp * density
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildMainScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#060A14"))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
        }

        // CABECALHO COM LOGO NEON |S|
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        header.addView(BrandLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginEnd = dp(12) }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "Dados Games v1.0"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        titleCol.addView(TextView(this).apply {
            text = "Banco de Jogos Wi-Fi • Smart TV Philco 40\""
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        header.addView(titleCol)

        netBadge = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg("#065F46", 99f, "#34D399", 2)
        }
        header.addView(netBadge)
        root.addView(header)

        // CARD DE STATUS WI-FI AUTOMATICO
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#0F172A", 16f, "#1E3A8A", 2)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        statusText = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(5f, 1.2f)
        }
        card.addView(statusText)
        root.addView(card)

        // BOTOES PRINCIPAIS ARREDONDADOS
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, dp(10))
        }
        btnRow.addView(Button(this).apply {
            text = "+ CARREGAR JOGO(S)"
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = gradientBtnBg("#0284C7", "#6D28D9", 14f, "#38BDF8")
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1.45f).apply { marginEnd = dp(8) }
            setOnClickListener { pickGamesLauncher.launch(arrayOf("*/*")) }
        })
        btnRow.addView(Button(this).apply {
            text = "↻ REENVIAR P/ TV"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            background = roundedBg("#111B33", 14f, "#38BDF8", 2)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
            setOnClickListener {
                DadosGamesServerService.start(this@MainActivity)
                Toast.makeText(this@MainActivity, "Lista reenviada na rede Wi-Fi para a TV Philco!", Toast.LENGTH_SHORT).show()
                refreshUi()
            }
        })
        root.addView(btnRow)
        root.addView(Button(this).apply {
            text = "⚙ PERFIS GRÁFICOS (shadPS4 / VPU / Aether v5)"
            isAllCaps = false; textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            background = roundedBg("#0F172A", 12f, "#7C3AED", 2)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(10) }
            setOnClickListener { GraphicsProfileDialogHelper.show(this@MainActivity) { refreshUi() } }
        })


        // FILTROS RAPIDOS POR PLATAFORMA
        filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(14))
        }
        root.addView(filterRow)

        countText = TextView(this).apply {
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(countText)

        gamesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(gamesContainer)
        scroll.addView(root)
        return scroll
    }

    private fun renderFilters() {
        filterRow.removeAllViews()
        val options = listOf("TODOS" to "Todos", "PS4/PS5" to "PS4/PS5", "PS2/PS3" to "PS2/PS3", "SAVE" to "Saves")
        for ((key, label) in options) {
            val active = (selectedFilter == key)
            filterRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = if (active) gradientBtnBg("#0284C7", "#7C3AED", 99f, "#FFFFFF")
                else roundedBg("#0F172A", 99f, "#273452", 1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    selectedFilter = key
                    refreshUi()
                }
            })
        }
    }

    private fun refreshUi() {
        renderFilters()
        val st = AutoWifiNetworkEngine.getStatus(this)
        val inet = if (st.hasInternet) "Internet OK" else "Rede Local"
        netBadge.text = if (st.connected) "● ${st.transport}" else "○ Offline"
        netBadge.background = if (st.connected) roundedBg("#065F46", 99f, "#34D399", 2) else roundedBg("#7F1D1D", 99f, "#F87171", 2)

        statusText.text = buildString {
            append(if (st.connected) "● Conectado automaticamente ($inet)" else "○ Aguardando rede Wi-Fi do celular")
            append("\nIP local: ${st.ipAddress}:${DadosGamesServerService.HTTP_WS_PORT}")
            append("\nAnúncio automático para a Smart TV Philco ativo")
        }

        val allGames = GameCatalogStore.listGames(this)
        val games = when (selectedFilter) {
            "TODOS" -> allGames
            "SAVE" -> allGames.filter { it.platform.contains("SAVE", true) }
            "PS4/PS5" -> allGames.filter { it.platform.contains("PS4", true) || it.platform.contains("PS5", true) }
            "PS2/PS3" -> allGames.filter { it.platform.contains("PS2", true) || it.platform.contains("PS3", true) }
            else -> allGames
        }
        countText.text = "Jogos prontos para a TV (${games.size}/${allGames.size})"
        gamesContainer.removeAllViews()

        if (games.isEmpty()) {
            gamesContainer.addView(TextView(this).apply {
                text = if (allGames.isEmpty()) {
                    "Toque em \"+ CARREGAR JOGO(S)\" para escolher arquivos do celular. A Smart TV Philco recebe a lista automaticamente."
                } else {
                    "Nenhum arquivo nessa categoria."
                }
                textSize = 13.5f
                setTextColor(Color.parseColor("#94A3B8"))
                background = roundedBg("#0F172A", 14f, "#1E293B", 2)
                setPadding(dp(18), dp(20), dp(18), dp(20))
            })
            return
        }

        for (g in games) {
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#0F172A", 14f, "#273452", 2)
                setPadding(dp(14), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            }
            info.addView(TextView(this).apply {
                text = g.name
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            info.addView(TextView(this).apply {
                text = "${g.platform}  •  ${GameCatalogStore.formatSize(g.sizeBytes)}"
                textSize = 12f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, dp(3), 0, 0)
            })
            itemRow.addView(info)
            itemRow.addView(Button(this).apply {
                text = "✕"
                textSize = 14f
                setTextColor(Color.WHITE)
                background = roundedBg("#7F1D1D", 99f, "#EF4444", 2)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setOnClickListener {
                    GameCatalogStore.removeById(this@MainActivity, g.id)
                    refreshUi()
                }
            })
            gamesContainer.addView(itemRow)
        }
    }

    override fun onPostCreate(savedInstanceState: android.os.Bundle?) {
        super.onPostCreate(savedInstanceState)
        DgQuickBarHelper.attach(this)
        DgQuickBarHelper.attach(this)
        BinaryGameProcessorEngine.getInstance(this).processAllKnownFoldersAsync(null)
    }

    private fun DgQuickBarHelper.attach(this) {
        try {
            val bar = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                setPadding(12, 8, 12, 8)
            }
            val btnBin = android.widget.Button(this).apply {
                text = "⚡ Binário TV"
                textSize = 11f
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.parseColor("#CC0B3D91"))
                setOnClickListener {
                    BinaryGameProcessorEngine.getInstance(this@MainActivity)
                        .processAllKnownFoldersAsync(this@MainActivity)
                }
            }
            val btnWifi = android.widget.Button(this).apply {
                text = "📶 Wi-Fi"
                textSize = 11f
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.parseColor("#CC0A6E7A"))
                setOnClickListener {
                    WifiSelectorHelper.showWifiDialog(this@MainActivity)
                }
            }
            bar.addView(btnBin)
            bar.addView(btnWifi)
            val lp = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM or android.view.Gravity.END
            ).apply {
                setMargins(0, 0, 20, 24)
            }
            addContentView(bar, lp)
        } catch (_: Exception) {
        }
    }


    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == EmulatorHubDialog.REQ_MEDIA_PROJECTION && resultCode == RESULT_OK && data != null) {
            ScreenBroadcastService.start(this, resultCode, data)
            android.widget.Toast.makeText(this, "Stream v5 ativo!", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun DgQuickBarHelper.attach(this) {
        try {
            val btn = android.widget.Button(this).apply {
                text = "🎮 v5 & TV"
                textSize = 11f
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.parseColor("#CC4C1D95"))
                setOnClickListener { EmulatorHubDialog.show(this@MainActivity) }
            }
            val lp = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM or android.view.Gravity.START
            ).apply { setMargins(20, 0, 0, 24) }
            addContentView(btn, lp)
        } catch (_: Exception) {}
    }

}
