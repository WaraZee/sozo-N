package com.example.focusguardv2.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.study.ACHIEVEMENT_MILLIS
import com.example.focusguardv2.study.StudySummary
import com.example.focusguardv2.ui.theme.StudyGold
import com.example.focusguardv2.ui.theme.StudyWash
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun StudyCalendar(summary: StudySummary) {
    val colors = MaterialTheme.colorScheme
    val today = summary.weekStart.plusDays(summary.todayIndex.toLong())
    val current = YearMonth.from(today)
    var monthsBack by rememberSaveable { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val month = current.minusMonths(monthsBack.toLong())
    val daily = remember(summary.history) { summary.history.associate { it.date to it.millis } }
    val days = month.lengthOfMonth()
    val offset = month.atDay(1).dayOfWeek.value - 1
    val achieved = (1..days).count { (daily[month.atDay(it)] ?: 0L) >= ACHIEVEMENT_MILLIS }

    StudyPanel {
        Text("学習カレンダー", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { monthsBack++ }) { Icon(FocusIcons.Previous, "前の月") }
            Text("${month.year}年 ${month.monthValue}月", Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { monthsBack-- }, enabled = monthsBack > 0) { Icon(FocusIcons.Next, "次の月") }
        }
        Text("学習達成  $achieved / $days 日", color = colors.primary, style = MaterialTheme.typography.labelMedium)
        Row(Modifier.fillMaxWidth()) {
            studyWeekdays.forEach {
                Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat((offset + days + 6) / 7) { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(7) { weekday ->
                        val number = week * 7 + weekday - offset + 1
                        if (number !in 1..days) Spacer(Modifier.weight(1f))
                        else {
                            val date = month.atDay(number)
                            CalendarDay(date, daily[date] ?: 0, date == today, Modifier.weight(1f)) {
                                selected = date.toEpochDay()
                            }
                        }
                    }
                }
            }
        }
        Text("青いチェックは10分以上、金色の点は10分未満の記録です。",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    selected?.let(LocalDate::ofEpochDay)?.let { date ->
        StudyTimeDialog(date.format(studyDateFormat), daily[date] ?: 0) { selected = null }
    }
}

@Composable
private fun CalendarDay(date: LocalDate, millis: Long, isToday: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val status = when {
        millis >= ACHIEVEMENT_MILLIS -> "達成"
        millis > 0 -> "記録あり"
        else -> "記録なし"
    }
    Surface(modifier, shape = RoundedCornerShape(9.dp), color = if (isToday) StudyWash else colors.surface) {
        Column(Modifier.fillMaxWidth().heightIn(min = 42.dp)
            .clickable(onClickLabel = "学習時間を表示", onClick = onClick)
            .semantics { contentDescription = "${if (isToday) "今日、" else ""}${date.dayOfMonth}日、$status" }
            .padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(date.dayOfMonth.toString(), color = if (isToday) colors.primary else colors.onSurface,
                style = if (isToday) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium)
            Box(Modifier.height(14.dp), contentAlignment = Alignment.Center) {
                if (millis >= ACHIEVEMENT_MILLIS) Icon(FocusIcons.Check, null, Modifier.size(14.dp), tint = colors.primary)
                else if (millis > 0) Box(Modifier.size(5.dp).background(StudyGold, CircleShape))
            }
        }
    }
}
