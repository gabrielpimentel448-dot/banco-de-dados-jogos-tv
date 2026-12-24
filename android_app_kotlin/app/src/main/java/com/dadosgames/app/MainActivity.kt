package com.dadosgames.app

import android.widget.Toast

import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private lateinit var walStore: DadosGamesWalStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DadosGamesServerService.start(this)
        val localIp = NetworkUtils.getLocalWifiIp(this)
        Toast.makeText(this, "Dados Games Online: http://$localIp:8766", Toast.LENGTH_LONG).show()
        walStore = DadosGamesWalStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0C10"))
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Dados Games v1.0 • SQLite WAL + DGM1"
            textSize = 22f
            setTextColor(Color.parseColor("#38BDF8"))
        }

        val status = TextView(this).apply {
            text = "Banco binário local pronto para sincronizar com a Smart TV Philco 40\"."
            textSize = 15f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 24, 0, 0)
        }

        root.addView(title)
        root.addView(status)
        setContentView(root)
    }

    override fun onDestroy() {
        walStore.close()
        super.onDestroy()
    }
}
