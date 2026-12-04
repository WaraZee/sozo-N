package com.example.focusguardv2.network

import android.content.Context

data class RobotSettings(val host: String = "", val port: String = "8000", val token: String = "") {
    fun validationError(): String? {
        val parts = host.split('.')
        val ip = parts.mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || ip.size != 4 || parts.any { it.isEmpty() || it.length > 3 || !it.all(Char::isDigit) } ||
            ip.any { it !in 0..255 } || parts.zip(ip).any { (s, i) -> s != i.toString() }) return "IPv4アドレスを入力してください"
        val local = ip[0] == 10 || ip[0] == 192 && ip[1] == 168 ||
            ip[0] == 172 && ip[1] in 16..31 || ip[0] == 127
        if (!local) return "接続先はローカルIPv4アドレスに限定しています"
        if (port.toIntOrNull() !in 1..65535) return "ポートは1〜65535で指定してください"
        if (token.length !in 16..256 || !token.all { it.code in 33..126 }) return "トークンは空白なしの半角英数字・記号16〜256文字にしてください"
        return null
    }

    // data classの自動toStringからトークンが漏れないようにする。
    override fun toString() = "RobotSettings(host=$host, port=$port, token=<redacted>)"
}

class RobotSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("robot_connection", Context.MODE_PRIVATE)
    fun load() = RobotSettings(prefs.getString("host", "").orEmpty(),
        prefs.getString("port", "8000").orEmpty(), prefs.getString("token", "").orEmpty())
    fun save(settings: RobotSettings) {
        prefs.edit().putString("host", settings.host).putString("port", settings.port)
            .putString("token", settings.token).apply()
    }
}
