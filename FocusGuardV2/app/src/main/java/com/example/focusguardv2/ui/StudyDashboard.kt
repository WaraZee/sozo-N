package com.example.focusguardv2.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.study.ACHIEVEMENT_MILLIS
import com.example.focusguardv2.study.StudySummary
import com.example.focusguardv2.study.StudyProgress
import com.example.focusguardv2.ui.theme.StudyGold
import com.example.focusguardv2.ui.theme.StudyGoldWash

@Composable
internal fun StudyPanel(compact: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp), content = content)
    }
}

@Composable
internal fun StudyAchievements(summary: StudySummary, progress: StudyProgress? = null, studying: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    StudyPanel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("達成状況", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(FocusIcons.Star, null, Modifier.size(15.dp), tint = StudyGold)
                Text(catTitle(summary.points), color = StudyGold, style = MaterialTheme.typography.labelMedium)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Achievement(FocusIcons.Flame, "連続学習", "${summary.streak}日", Modifier.weight(1f))
            Achievement(FocusIcons.Star, "累積ポイント", "${summary.points} pt", Modifier.weight(1f))
            Achievement(FocusIcons.Check, "達成セッション", "${summary.completedSessions}回", Modifier.weight(1f))
        }
        if (progress != null) {
            HorizontalDivider(color = colors.outlineVariant)
            NextAchievements(progress, studying)
        }
        val next = listOf(5L, 20L, 50L).firstOrNull { it > summary.points }
        next?.let {
            Text("次の称号「${catTitle(it)}」まで あと ${it - summary.points} pt",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Achievement(icon: ImageVector, label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(29.dp).background(StudyGoldWash, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(17.dp), tint = StudyGold)
        }
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun StudyRecordsScreen(summary: StudySummary, onHome: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            StudyPanel {
                Text("学習モードの使用時間", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("今日" to summary.todayMillis, "今週" to summary.weekMillis.sum(), "累計" to summary.totalMillis)
                        .forEach { (label, time) ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                Text(formatStudyTime(time), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                }
            }
        }
        item {
            StudyPanel {
                StudyPeriodChart(summary, browseHistory = true)
            }
        }
        item { StudyAchievements(summary) }
        item { StudyCalendar(summary) }
        item { Text("日別の記録", style = MaterialTheme.typography.titleLarge) }
        if (summary.history.isEmpty()) {
            item {
                StudyPanel {
                    Icon(FocusIcons.Records, null, tint = colors.primary)
                    Text("まだ学習記録がありません", style = MaterialTheme.typography.titleMedium)
                    Text("ホームの「勉強開始」から記録できます。", color = colors.onSurfaceVariant)
                    OutlinedButton(onClick = onHome) { Text("ホームへ") }
                }
            }
        }
        items(summary.history, key = { it.date.toEpochDay() }) { day ->
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant)) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (day.millis >= ACHIEVEMENT_MILLIS) {
                        Icon(FocusIcons.Check, "達成日", Modifier.size(18.dp), tint = StudyGold)
                    }
                    Text(day.date.format(studyDateFormat), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(formatStudyTime(day.millis), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

internal fun formatStudyTime(millis: Long): String {
    val seconds = millis / 1_000
    return when {
        seconds >= 3600 -> "${seconds / 3600}時間${seconds / 60 % 60}分"
        seconds >= 60 -> "${seconds / 60}分${seconds % 60}秒"
        else -> "${seconds}秒"
    }
}
