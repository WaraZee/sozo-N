package com.example.focusguardv2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.monitoring.AppPolicy
import com.example.focusguardv2.monitoring.MonitorState
import com.example.focusguardv2.network.ConnectionState

@Composable
internal fun FocusSettingsScreen(
    state: MonitorState,
    usageGranted: Boolean,
    notificationsGranted: Boolean,
    connection: ConnectionState,
    chat: StudyChatViewModel,
    calculatorCandidates: List<String>,
    weeklyGoalMinutes: Int,
    onWeeklyGoalSave: (Int) -> Unit,
    message: String?,
    onConnectionSettings: () -> Unit,
    onConnectionTest: () -> Unit,
    onUsageSettings: () -> Unit,
    onNotificationPermission: () -> Unit,
    onNotificationSettings: () -> Unit,
    onBatterySettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        message?.let { Text(it, color = colors.error) }
        WeeklyGoalSettings(weeklyGoalMinutes, onWeeklyGoalSave)
        GeminiSettings(chat)
        StudyPanel(compact = true) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(FocusIcons.Link, null, tint = colors.primary)
                Text("ロボット接続", style = MaterialTheme.typography.titleLarge)
            }
            Text(connection.message, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text("同じWi-Fiで接続します。テスト時はベルは鳴りません。",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Button(onClick = onConnectionSettings, modifier = Modifier.fillMaxWidth(), enabled = !connection.busy) {
                Text("接続先・認証トークンを設定")
            }
            OutlinedButton(onClick = onConnectionTest, modifier = Modifier.fillMaxWidth(), enabled = !connection.busy) {
                Text("接続テスト")
            }
        }
        StudyPanel(compact = true) {
            Text("必要な権限", style = MaterialTheme.typography.titleLarge)
            Text(if (usageGranted) "使用状況アクセス · 許可済み" else "使用状況アクセス · 未許可")
            OutlinedButton(onClick = onUsageSettings) { Text("使用状況アクセスを設定") }
            Text(if (notificationsGranted) "警告通知 · 有効" else "警告通知 · 未許可／無効")
            if (!notificationsGranted) Button(onClick = onNotificationPermission) { Text("通知を許可") }
            TextButton(onClick = onNotificationSettings) { Text("通知・警告チャンネルの設定") }
            TextButton(onClick = onBatterySettings) { Text("アプリ情報・バッテリー設定") }
            Text("画面を閉じても学習モードは継続します。強制停止や端末再起動後は、ホームから再開してください。",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        StudyPanel(compact = true) {
            Text("学習モードで使えるアプリ", style = MaterialTheme.typography.titleLarge)
            Text(AppPolicy.musicPackages.values.joinToString("、"))
            Text(if (AppPolicy.designatedCalculatorPackage == null) "指定電卓 · 未設定" else "指定電卓 · 設定済み",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text("学習モード中、対象外のアプリを25秒使うと警告が鳴ります。",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        StudyPanel(compact = true) {
            TextButton(onClick = { diagnostics = !diagnostics }) {
                Text(if (diagnostics) "開発者向け情報を閉じる" else "開発者向け情報を表示")
            }
            if (diagnostics) {
                Text(state.message)
                Text("非許可アプリの連続使用：${state.elapsedSeconds} / 25 秒")
                Text("今回の警告：${state.warningCount} 回")
                Text("検出パッケージ：${state.foregroundPackage ?: "未検出"}")
                Text("直近の対象アプリ：${state.lastExternalPackage ?: "未検出"}")
                AppPolicy.musicPackages.forEach { (packageName, name) ->
                    Text("$name · $packageName", style = MaterialTheme.typography.bodySmall)
                }
                Text("指定電卓：${AppPolicy.designatedCalculatorPackage ?: "未指定"}")
                Text("電卓候補", style = MaterialTheme.typography.titleMedium)
                if (calculatorCandidates.isEmpty()) {
                    Text("候補が見つかりませんでした。電卓を開いて戻り、直近の対象アプリを確認してください。")
                } else {
                    calculatorCandidates.forEach { Text(it) }
                }
                TextButton(onClick = onRefresh) { Text("権限・電卓候補を再確認") }
                Text("分割画面・ピクチャーインピクチャーでの前面判定には制限があります。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
