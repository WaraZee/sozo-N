package com.example.focusguardv2.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.focusguardv2.monitoring.MonitorState
import com.example.focusguardv2.network.ConnectionState
import com.example.focusguardv2.study.ACHIEVEMENT_MILLIS
import com.example.focusguardv2.study.StudySummary
import com.example.focusguardv2.study.studyProgress
import com.example.focusguardv2.ui.theme.StudyBlue
import com.example.focusguardv2.ui.theme.StudyGold
import com.example.focusguardv2.ui.theme.StudyGoldWash
import com.example.focusguardv2.ui.theme.StudyWash
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.time.ZonedDateTime
import java.util.Locale

internal val studyDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPANESE)

@Composable
internal fun FocusGuardHome(
    state: MonitorState,
    summary: StudySummary,
    ready: Boolean,
    message: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSettings: () -> Unit,
    onRecords: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val startedAt = state.studyStartedElapsedMillis.takeIf { state.running }
    val elapsed = liveStudyElapsed(startedAt)
    val unrecorded = startedAt?.let { (it + elapsed - (summary.checkpointElapsedMillis ?: it)).coerceIn(0, elapsed) } ?: 0L
    val now = ZonedDateTime.now()
    val today = now.toLocalDate()
    val midnight = today.atStartOfDay(now.zone).toInstant().toEpochMilli()
    val unrecordedToday = minOf(unrecorded, (now.toInstant().toEpochMilli() - midnight).coerceAtLeast(0))
    val recordedToday = if (today == summary.weekStart.plusDays(summary.todayIndex.toLong())) summary.todayMillis
        else summary.history.firstOrNull { it.date == today }?.millis ?: 0
    val todayMillis = recordedToday + unrecordedToday
    val totalMillis = summary.totalMillis + unrecorded
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(shape = RoundedCornerShape(24.dp), color = StudyWash, contentColor = colors.onSurface) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("今日の学習時間", style = MaterialTheme.typography.titleMedium)
                    Icon(FocusIcons.Clock, null, Modifier.size(24.dp), tint = StudyBlue)
                }
                Text(formatStudyTime(todayMillis),
                    fontSize = 39.sp, lineHeight = 47.sp, fontWeight = FontWeight.Bold)
                if (state.running) {
                    LiveStudyTime(elapsed)
                } else {
                    Text(
                        if (todayMillis >= ACHIEVEMENT_MILLIS) "今日の学習達成！"
                        else "まずは10分。まねきねこが応援しています。",
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = if (state.running) onStop else onStart,
                    enabled = state.running || ready,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = if (state.running) ButtonDefaults.buttonColors(
                        containerColor = colors.onPrimaryContainer,
                    ) else ButtonDefaults.buttonColors(),
                ) {
                    Icon(if (state.running) FocusIcons.Stop else FocusIcons.Play, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.running) "勉強終了" else "勉強開始")
                }
                if (!ready && !state.running) {
                    TextButton(onClick = onSettings) { Text("学習モードに必要な権限を設定") }
                }
                message?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
                if (state.running && state.message == "継続警告中") {
                    Text("警告中 · 学習に戻りましょう", color = colors.error, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("今週の学習", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onRecords) {
                Text("記録を見る")
                Icon(FocusIcons.Next, null, Modifier.size(16.dp))
            }
        }
        StudyPanel {
            StudyPeriodChart(summary, browseHistory = false)
            HorizontalDivider(color = colors.outlineVariant)
            WeeklyGoalProgress(summary.weekMillis.sum(), summary.weeklyGoalMinutes, onSettings)
        }
        StudyAchievements(summary.copy(points = totalMillis / ACHIEVEMENT_MILLIS),
            studyProgress(totalMillis, todayMillis, elapsed), studying = state.running)
    }
}

@Composable
internal fun RobotIndicator(connection: ConnectionState, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val reachable = connection.message.startsWith("接続テスト成功") || connection.message.startsWith("ロボットが")
    val label = when {
        connection.busy -> "確認中"
        connection.message.startsWith("警告通信が途絶えました") -> "警告通信切断"
        reachable -> "前回確認済"
        connection.message.contains("未接続テスト") -> "未確認"
        else -> "未接続"
    }
    val tint = if (reachable || connection.busy) colors.primary else StudyGold
    Surface(onClick = onSettings, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.semantics { contentDescription = "ロボット $label。接続設定" },
        color = if (reachable || connection.busy) StudyWash else StudyGoldWash, contentColor = tint) {
        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(FocusIcons.Link, null, Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
            Icon(FocusIcons.Next, null, Modifier.size(15.dp))
        }
    }
}

@Composable
private fun liveStudyElapsed(startedAt: Long?): Long {
    var elapsed by remember(startedAt) {
        mutableLongStateOf(startedAt?.let { (SystemClock.elapsedRealtime() - it).coerceAtLeast(0) } ?: 0)
    }
    LaunchedEffect(startedAt) {
        if (startedAt != null) {
            while (true) {
                elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0)
                delay(1_000 - elapsed % 1_000)
            }
        }
    }
    return elapsed
}

@Composable
private fun LiveStudyTime(elapsed: Long) {
    val seconds = elapsed / 1_000
    val text = if (seconds >= 3600) "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(7.dp).background(StudyBlue, CircleShape))
        Text("学習モード中 · 今回 $text", style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)
    }
}
