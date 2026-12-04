package com.example.focusguardv2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.network.GEMINI_MODEL

@Composable
internal fun GeminiSettings(chat: StudyChatViewModel) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val available = !chat.settingsBusy && chat.pending == null
    val colors = MaterialTheme.colorScheme
    StudyPanel(compact = true) {
        Text("AI学習チャット設定", style = MaterialTheme.typography.titleLarge)
        Text("$GEMINI_MODEL · ${if (chat.keyConfigured) "キー登録済み" else "キー未登録"}",
            style = MaterialTheme.typography.bodySmall)
        Text("Google AI Studioの無料枠・課金未設定プロジェクトのキーを使用してください。",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { editing = true }, enabled = available, modifier = Modifier.fillMaxWidth()) {
            Text(if (chat.keyConfigured) "APIキーを変更" else "APIキーを登録")
        }
        if (chat.keyConfigured) {
            OutlinedButton(onClick = chat::checkConnection, enabled = available, modifier = Modifier.fillMaxWidth()) {
                Text("Gemini接続・回答生成を確認")
            }
            TextButton(onClick = { deleting = true }, enabled = available) { Text("APIキーを削除") }
        }
        if (chat.settingsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        chat.settingsMessage?.let {
            Text(it, color = if (chat.settingsError) colors.error else colors.primary,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (editing) {
        // キー入力は再生成時のBundleや保存可能なUI状態に入れない。
        var input by remember { mutableStateOf("") }
        var confirmed by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!chat.settingsBusy) editing = false },
            title = { Text("Gemini APIキー") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(input, { if (it.length <= 512) input = it }, label = { Text("APIキー") },
                        singleLine = true, enabled = !chat.settingsBusy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, enabled = !chat.settingsBusy)
                        Text("キーのプロジェクトが無料枠で、課金未設定であることを確認しました。",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (chat.settingsError) chat.settingsMessage?.let { Text(it, color = colors.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = available && confirmed && input.isNotBlank(), onClick = {
                    chat.saveKey(input, confirmed) {
                        input = ""
                        editing = false
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = false }, enabled = !chat.settingsBusy) { Text("キャンセル") } },
        )
    }
    if (deleting) {
        AlertDialog(onDismissRequest = { deleting = false },
            title = { Text("APIキーを削除しますか？") },
            text = { Text("この端末から保存済みのキーを削除します。") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    chat.deleteKey()
                }) { Text("削除") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("キャンセル") } })
    }
}
