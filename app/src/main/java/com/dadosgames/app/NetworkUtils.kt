package com.dadosgames.app

import android.content.Context

object NetworkUtils {
    fun getLocalWifiIp(context: Context): String = AutoWifiNetworkEngine.getStatus(context).ipAddress
}
