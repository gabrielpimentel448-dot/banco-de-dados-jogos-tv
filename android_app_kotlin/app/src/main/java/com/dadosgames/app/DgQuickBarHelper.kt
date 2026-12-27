package com.dadosgames.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout

object DgQuickBarHelper {

    private fun dp(activity: Activity, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    private fun pillBg(fillHex: String, strokeHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 26f
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
        }

    fun attach(activity: Activity) {
        val root = activity.window.decorView as FrameLayout
        if (root.findViewWithTag<View>("dg_quick_bar_v6") != null) return

        val container = LinearLayout(activity).apply {
            tag = "dg_quick_bar_v6"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg("#CC071326", "#6638BDF8")
            setPadding(dp(activity, 6), dp(activity, 4), dp(activity, 6), dp(activity, 4))
        }

        val btnGroup = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.VISIBLE
        }

        fun makeBtn(label: String, bgHex: String, strokeHex: String, onClick: () -> Unit): Button {
            return Button(activity).apply {
                text = label
                textSize = 10.5f
                isAllCaps = false
                isFocusable = true
                setTextColor(Color.WHITE)
                background = pillBg(bgHex, strokeHex)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(activity, 5) }
                setOnClickListener { onClick() }
            }
        }

        val toggleBtn = makeBtn("⚡", "#DD0F172A", "#9938BDF8") {
            btnGroup.visibility = if (btnGroup.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        btnGroup.addView(makeBtn("📶 Wi-Fi", "#CC0A5C6B", "#9922D3EE") { WifiBluetoothHelper.showWifiDialog(activity) })
        btnGroup.addView(makeBtn("🔵 BT", "#CC1E3A8A", "#9960A5FA") { WifiBluetoothHelper.showBluetoothDialog(activity) })
        btnGroup.addView(makeBtn("🎮 Emulador", "#CC4C1D95", "#99A855F7") { EmulatorHubDialog.show(activity) })

        container.addView(toggleBtn)
        container.addView(btnGroup)

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(activity, 12), 0, 0, dp(activity, 14)) }

        activity.addContentView(container, lp)
    }
}
