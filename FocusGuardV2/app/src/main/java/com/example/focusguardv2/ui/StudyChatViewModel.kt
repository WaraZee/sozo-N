package com.example.focusguardv2.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.focusguardv2.network.ChatRequestException
import com.example.focusguardv2.network.ChatTurn
import com.example.focusguardv2.network.MAX_QUESTION_CHARS
import com.example.focusguardv2.network.GeminiKeyStore
import com.example.focusguardv2.network.StudyChatClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StudyChatViewModel(application: Application) : AndroidViewModel(application) {
    private val keys = GeminiKeyStore(application)
    private val client = StudyChatClient()
    var turns by mutableStateOf(emptyList<ChatTurn>())
        private set
    var draft by mutableStateOf("")
        private set
    var pending by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var keyConfigured by mutableStateOf(keys.isConfigured())
        private set
    var settingsBusy by mutableStateOf(false)
        private set
    var settingsMessage by mutableStateOf<String?>(null)
        private set
    var settingsError by mutableStateOf(false)
        private set

    fun edit(text: String) {
        draft = text
        error = null
    }

    fun send() {
        if (pending != null || settingsBusy) return
        val question = draft.trim()
        if (question.isEmpty()) return
        if (question.codePointCount(0, question.length) > MAX_QUESTION_CHARS) {
            error = "質問は1〜1000文字で入力してください。"
            return
        }
        if (!keyConfigured) {
            error = "設定タブの「AI学習チャット設定」で Gemini APIキーを登録してください。"
            return
        }
        val history = turns
        pending = question
        error = null
        viewModelScope.launch {
            try {
                val turn = client.ask(readKey(), question, history)
                turns = (turns + turn).takeLast(50)
                draft = ""
            } catch (failure: ChatRequestException) {
                error = failure.message
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Geminiに接続できませんでした。設定とインターネット接続を確認してください。"
            } finally {
                pending = null
            }
        }
    }

    fun saveKey(input: String, freeTierConfirmed: Boolean, onSaved: () -> Unit) {
        val key = input.trim()
        if (!freeTierConfirmed || key.length !in 16..512 || key.any { it.code !in 33..126 || it == '"' || it == '\'' }) {
            settingsMessage = "APIキーの入力と、課金未設定の無料枠プロジェクトの確認が必要です。"
            settingsError = true
            return
        }
        updateSettings("APIキーを保存しました。", onSaved) {
            withContext(Dispatchers.IO) { keys.save(key) }
            error = null
        }
    }

    fun deleteKey() = updateSettings("APIキーを削除しました。") {
        withContext(Dispatchers.IO) { keys.delete() }
        error = null
    }

    fun checkConnection() = updateSettings("モデル情報の取得と、短い回答の生成に成功しました。") {
        client.checkConnection(readKey())
    }

    private fun updateSettings(success: String, onSuccess: () -> Unit = {}, action: suspend () -> Unit) {
        if (pending != null || settingsBusy) return
        settingsBusy = true
        settingsError = false
        settingsMessage = null
        viewModelScope.launch {
            try {
                action()
                settingsMessage = success
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ChatRequestException) {
                settingsMessage = failure.message
                settingsError = true
            } catch (_: Exception) {
                settingsMessage = "APIキーを処理できませんでした。削除してから再登録してください。"
                settingsError = true
            } finally {
                keyConfigured = keys.isConfigured()
                settingsBusy = false
            }
        }
    }

    private suspend fun readKey(): String {
        val key = try {
            withContext(Dispatchers.IO) { keys.read() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw ChatRequestException("保存したAPIキーを読み取れません。AI学習チャット設定で削除して再登録してください。")
        }
        return key ?: throw ChatRequestException("AI学習チャット設定で Gemini APIキーを登録してください。")
    }
}
