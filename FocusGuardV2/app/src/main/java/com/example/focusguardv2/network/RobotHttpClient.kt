package com.example.focusguardv2.network

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

internal class WarningRejected(val status: Int) : Exception()

/** リダイレクト・自動再送・ディスクキューなし。呼出元はIOスレッドで実行する。 */
class RobotHttpClient {
    internal fun warning(settings: RobotSettings, id: String, action: String, sequence: Int) {
        val body = JSONObject().put("event_id", id).put("action", action)
            .put("sequence", sequence).put("created_at_ms", System.currentTimeMillis())
        val (code, response) = exchange(settings, "alarm/session", body)
        if (code != 200) throw WarningRejected(code)
        require(response?.optString("result") == action && response.optString("event_id") == id)
    }

    fun request(settings: RobotSettings, eventId: String? = null, createdAt: Long = 0): String {
        val body = eventId?.let { JSONObject().put("event_id", it).put("created_at_ms", createdAt) }
        val (code, result) = exchange(settings, if (eventId == null) "status" else "alarm", body)
        if (code != 200) return when (code) {
            401 -> "認証失敗：トークンを確認してください"
            408 -> "古い警告を破棄しました（端末とサーバーの時刻も確認）"
            else -> "通信失敗：HTTP $code（再送しません）"
        }
        val response = checkNotNull(result)
        return if (eventId == null) {
            require(response.optString("status") == "ok")
            if (response.optString("mode") == "BuildHatActuator") {
                if (response.optJSONObject("actuator")?.optBoolean("faulted") == true)
                    "接続テスト成功（モーター異常：確認・再起動が必要）"
                else "接続テスト成功（Build HATベル有効・テストでは駆動しません）"
            } else "接続テスト成功（疑似ベル・スピーカー）"
        } else {
            require(response.optString("event_id") == eventId)
            when (response.optString("result")) {
                "executed" -> if (response.optString("mode") == "BuildHatActuator")
                    "警告送信成功（ベル回転完了）" else "警告送信成功（サーバー受付・疑似動作）"
                "duplicate" -> "重複警告をサーバー側で抑止しました"
                else -> error("Unexpected response")
            }
        }
    }

    private fun exchange(settings: RobotSettings, path: String, body: JSONObject?): Pair<Int, JSONObject?> {
        require(settings.validationError() == null)
        val connection = URL("http://${settings.host}:${settings.port}/$path")
            .openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 1_500
            connection.readTimeout = 1_500
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Authorization", "Bearer ${settings.token}")
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (code != 200) return code to null
            val response = connection.inputStream.use {
                val bytes = it.readNBytes(4097)
                require(bytes.size <= 4096)
                JSONObject(String(bytes, Charsets.UTF_8))
            }
            require(response.optString("service") == "focusguard" && response.optInt("protocol") == 1)
            return code to response
        } finally {
            connection.disconnect()
        }
    }
}
