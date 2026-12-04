package com.example.focusguardv2.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

const val MAX_QUESTION_CHARS = 1000
internal const val GEMINI_MODEL = "gemini-3.5-flash-lite"
private const val MODEL_PATH = "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL"
private const val MAX_HISTORY_TURNS = 3
private const val MAX_ANSWER_CHARS = 8000
private const val MAX_RESPONSE_BYTES = 256 * 1024
private const val TUTOR_PROMPT =
    "あなたは学習を支援する家庭教師です。必ず日本語で、考え方を順序立てて簡潔に説明してください。不確かなことは明示してください。" +
        "数式は標準的なLaTeXで書き、インラインは \\( と \\)、独立した式は \\[ と \\] で囲んでください。" +
        "行列の行区切りには \\\\ を使い、数式をコードブロックに入れないでください。"

data class ChatTurn(val question: String, val answer: String)

class ChatRequestException(message: String, internal val httpCode: Int? = null) : Exception(message)

private val transientCodes = setOf(500, 502, 503, 504)
private val retryDelays = longArrayOf(1_000, 2_000, 4_000)

internal suspend fun <T> retryGemini(
    pause: suspend (Long) -> Unit = { delay(it) },
    request: suspend () -> T,
): T {
    var retry = 0
    while (true) {
        try {
            return request()
        } catch (failure: ChatRequestException) {
            if (failure.httpCode !in transientCodes || retry == retryDelays.size) throw failure
            pause(retryDelays[retry++])
        }
    }
}

private val googleStatus = Regex("[A-Z][A-Z0-9_]{0,63}")
private val urlPattern = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
private val keyPattern = Regex("AIza[0-9A-Za-z_-]{35}")

internal fun redactGeminiError(message: String, privateTexts: List<String>): String {
    var sanitized = message
    privateTexts.flatMap { listOf(it) + it.lineSequence().map(String::trim).filter { line -> line.length >= 4 }.toList() }
        .filter(String::isNotBlank).distinct().sortedByDescending { it.length }.forEach {
            sanitized = sanitized.replace(it, "[非表示]", ignoreCase = true)
        }
    sanitized = urlPattern.replace(keyPattern.replace(sanitized, "[非表示]"), "[URL非表示]")
    return sanitized.replace(Regex("[\\p{Cc}\\p{Cf}]+"), " ").trim().take(480)
}

class StudyChatClient {
    suspend fun checkConnection(apiKey: String) {
        try {
            val response = request(apiKey, generate = null)
            val methods = response.optJSONArray("supportedGenerationMethods")
            if (response.optString("name") != "models/$GEMINI_MODEL" ||
                methods == null || (0 until methods.length()).none { methods.optString(it) == "generateContent" }) {
                throw ChatRequestException("固定モデルのテキスト生成を利用できません。キーの利用権限を確認してください。")
            }
        } catch (failure: ChatRequestException) {
            throw ChatRequestException("モデル情報の取得に失敗しました。\n${failure.message}")
        }
        try {
            ask(apiKey, "「接続OK」とだけ答えてください。", emptyList())
        } catch (failure: ChatRequestException) {
            throw ChatRequestException("モデル情報の取得は成功しました。回答生成は失敗しました。\n${failure.message}")
        }
    }

    suspend fun ask(apiKey: String, question: String, history: List<ChatTurn>): ChatTurn {
        val contents = JSONArray()
        val priorTurns = history.takeLast(MAX_HISTORY_TURNS)
        priorTurns.forEach { turn ->
            contents.put(content(turn.question).put("role", "user"))
            contents.put(content(turn.answer).put("role", "model"))
        }
        contents.put(content(question).put("role", "user"))
        val body = JSONObject()
            .put("systemInstruction", content(TUTOR_PROMPT).put("role", "user"))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("maxOutputTokens", 1024)
                .put("temperature", 0.3).put("responseMimeType", "text/plain"))
        val privateTexts = listOf(TUTOR_PROMPT, question) + priorTurns.flatMap { listOf(it.question, it.answer) }
        val response = request(apiKey, generate = body, privateTexts = privateTexts)
        val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
        val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
        val answer = buildString {
            if (parts != null) for (index in 0 until parts.length()) {
                val part = parts.optJSONObject(index) ?: continue
                if (!part.optBoolean("thought")) (part.opt("text") as? String)?.let { append(it) }
            }
        }.trim()
        if (answer.isEmpty()) {
            val reason = response.optJSONObject("promptFeedback")?.optString("blockReason")
                ?.takeIf(googleStatus::matches) ?: candidate?.optString("finishReason")?.takeIf(googleStatus::matches)
            throw ChatRequestException("回答を解析できませんでした。HTTP 200の応答に表示できるテキストがありません。" +
                (reason?.let { "\n応答の終了理由: $it" } ?: ""))
        }
        return ChatTurn(question, answer.take(MAX_ANSWER_CHARS).dropLastWhile { it.isHighSurrogate() })
    }

    private fun content(text: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))

    private suspend fun request(apiKey: String, generate: JSONObject?, privateTexts: List<String> = emptyList()): JSONObject =
        retryGemini { exchange(apiKey, generate, privateTexts) }

    private suspend fun exchange(
        apiKey: String,
        generate: JSONObject?,
        privateTexts: List<String>,
    ): JSONObject = withContext(Dispatchers.IO) {
        val path = if (generate == null) MODEL_PATH else "$MODEL_PATH:generateContent"
        val connection = URL(path).openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 25_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.setRequestProperty("Accept", "application/json")
            if (generate != null) {
                val payload = generate.toString().toByteArray(Charsets.UTF_8)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(payload.size)
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(payload) }
            }
            val code = connection.responseCode
            if (code != 200) {
                val error = runCatching {
                    connection.errorStream?.use { JSONObject(String(it.readNBytes(16_384), Charsets.UTF_8)) }
                        ?.optJSONObject("error")
                }.getOrNull()
                val status = error?.optString("status")?.takeIf(googleStatus::matches) ?: "なし"
                val detail = error?.optString("message")?.takeIf(String::isNotBlank)
                    ?.let { redactGeminiError(it, listOf(apiKey) + privateTexts) }?.ifBlank { "なし" } ?: "なし"
                throw ChatRequestException("${errorMessage(code, error)}\nHTTP $code · $status\n$detail", code)
            }
            val bytes = connection.inputStream.use { it.readNBytes(MAX_RESPONSE_BYTES + 1) }
            if (bytes.size > MAX_RESPONSE_BYTES) {
                throw ChatRequestException("回答を解析できませんでした。HTTP 200の応答が大きすぎます。")
            }
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: SocketTimeoutException) {
            throw ChatRequestException("Geminiの応答がタイムアウトしました。時間をおいてお試しください。")
        } catch (_: IOException) {
            throw ChatRequestException("Geminiに接続できません。インターネット接続を確認してください。")
        } catch (_: JSONException) {
            throw ChatRequestException("回答を解析できませんでした。HTTP 200の応答がJSON形式ではありません。")
        } finally {
            connection.disconnect()
        }
    }

    private fun errorMessage(code: Int, error: JSONObject?): String {
        val details = error?.optJSONArray("details")
        val invalidKey = details != null && (0 until details.length()).any {
            details.optJSONObject(it)?.optString("reason") in setOf("API_KEY_INVALID", "API_KEY_EXPIRED")
        }
        return when {
            code == 429 -> "Geminiの無料枠の利用上限に達しました。Google AI Studioで利用状況を確認してください。"
            code == 401 || invalidKey -> "Gemini APIキーが無効です。AI学習チャット設定で確認してください。"
            code == 403 -> "Geminiのアクセスが拒否されました。APIキーの制限とプロジェクトを確認してください。"
            code == 404 -> "固定モデルを利用できません。Google AI Studioで利用権限を確認してください。"
            error?.optString("status") == "FAILED_PRECONDITION" ->
                "このプロジェクトまたは地域では無料枠を利用できません。設定を確認してください。"
            code == 408 || code == 504 -> "Geminiサーバー側の処理がタイムアウトしました。"
            code in transientCodes -> "Geminiサーバーが一時エラーを返しました。"
            code >= 500 -> "Geminiサーバーがエラーを返しました。"
            code == 400 -> "Geminiがリクエストの形式やパラメータを受け付けませんでした。"
            else -> "Geminiへの接続に失敗しました。"
        }
    }
}
