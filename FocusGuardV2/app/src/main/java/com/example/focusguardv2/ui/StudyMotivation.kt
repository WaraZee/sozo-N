package com.example.focusguardv2.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.R
import com.example.focusguardv2.study.ACHIEVEMENT_MILLIS
import com.example.focusguardv2.study.StudyProgress
import com.example.focusguardv2.study.StudyResult

@Composable
internal fun ManekinekoMark(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_manekineko), contentDescription = null, modifier = modifier)
}

internal fun catTitle(points: Long) = when {
    points >= 50 -> "招福ねこ"
    points >= 20 -> "勉強ねこ"
    points >= 5 -> "がんばりねこ"
    else -> "見習いねこ"
}

@Composable
internal fun NextAchievements(progress: StudyProgress, studying: Boolean) {
    val colors = MaterialTheme.colorScheme
    val milestones = buildList {
        add("次の1ptまで" to progress.nextPointMillis)
        add((if (progress.todayRemainingMillis == 0L) "今日の学習" else "今日の達成まで") to progress.todayRemainingMillis)
        if (studying) add("今回の達成まで" to progress.sessionRemainingMillis)
    }
    milestones.forEachIndexed { index, (label, remaining) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(if (remaining == 0L) "達成！" else "あと ${formatStudyTime(remaining + 999)}",
                color = if (remaining == 0L) colors.tertiary else colors.primary,
                style = MaterialTheme.typography.labelMedium)
        }
        if (index == 0) {
            LinearProgressIndicator(
                progress = { 1f - progress.nextPointMillis.toFloat() / ACHIEVEMENT_MILLIS },
                modifier = Modifier.fillMaxWidth().height(4.dp),
            )
        }
    }
}

@Composable
internal fun WeeklyGoalProgress(usedMillis: Long, goalMinutes: Int, onSettings: () -> Unit) {
    if (goalMinutes == 0) {
        TextButton(onClick = onSettings) { Text("今週の目標時間を設定") }
        return
    }
    val goalMillis = goalMinutes * 60_000L
    val ratio = (usedMillis.toDouble() / goalMillis).coerceIn(0.0, 1.0)
    Text("今週の目標  ${formatStudyTime(usedMillis)} / ${formatStudyTime(goalMillis)}",
        style = MaterialTheme.typography.titleMedium)
    LinearProgressIndicator(progress = { ratio.toFloat() }, modifier = Modifier.fillMaxWidth())
    Text(if (usedMillis >= goalMillis) "100% · 週間目標を達成しました"
        else "${(ratio * 100).toInt()}% · あと ${formatStudyTime(goalMillis - usedMillis + 999)}",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun WeeklyGoalSettings(goalMinutes: Int, onSave: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    StudyPanel(compact = true) {
        Text("学習目標", style = MaterialTheme.typography.titleLarge)
        Text(if (goalMinutes > 0) "毎週 ${formatStudyTime(goalMinutes * 60_000L)}" else "週間目標は未設定です。")
        OutlinedButton(onClick = {
            input = goalMinutes.takeIf { it > 0 }?.toString().orEmpty()
            editing = true
        }) { Text("週間学習目標を設定") }
    }
    if (editing) {
        val minutes = input.toIntOrNull()?.takeIf { it in 0..10_080 }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("週間学習目標") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        input, { input = it.take(5) }, singleLine = true,
                        label = { Text("目標時間（分）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text("10時間なら600分。目標は毎週使われます。0分で解除できます。")
                }
            },
            confirmButton = {
                TextButton(enabled = minutes != null, onClick = {
                    minutes?.let(onSave)
                    editing = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("キャンセル") } },
        )
    }
}

@Composable
internal fun StudyResultDialog(result: StudyResult, onDismiss: () -> Unit) {
    val achieved = result.durationMillis >= ACHIEVEMENT_MILLIS
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { ManekinekoMark(Modifier.size(48.dp)) },
        title = { Text("学習おつかれさまでした") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("今回の学習  ${formatStudyTime(result.durationMillis)}")
                Text("今日の累計  ${formatStudyTime(result.todayMillis)}")
                if (result.earnedPoints > 0) Text("獲得ポイント  +${result.earnedPoints} pt")
                Text(if (achieved) "セッション達成" else "セッション達成は10分から",
                    style = MaterialTheme.typography.titleMedium)
                Text(if (achieved) "よくできました。まねきねこも喜んでいます。"
                    else "今日の一歩を、まねきねこが見守っていました。")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}
