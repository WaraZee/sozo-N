package com.example.focusguardv2.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import com.example.focusguardv2.study.StudyBar
import com.example.focusguardv2.study.StudyPeriod
import com.example.focusguardv2.study.StudySummary
import com.example.focusguardv2.study.studyBars
import com.example.focusguardv2.ui.theme.StudyBlue
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.time.LocalDate

internal val studyWeekdays = listOf("月", "火", "水", "木", "金", "土", "日")

@Composable
internal fun StudyPeriodChart(summary: StudySummary, browseHistory: Boolean) {
    val periods = StudyPeriod.entries
    val pager = rememberPagerState { periods.size }
    val scope = rememberCoroutineScope()
    var windows by rememberSaveable { mutableStateOf(intArrayOf(0, 0, 0)) }
    var selected by remember { mutableStateOf<StudyBar?>(null) }
    val daily = remember(summary.history) { summary.history.associate { it.date to it.millis } }
    val today = summary.weekStart.plusDays(summary.todayIndex.toLong())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        periods.forEachIndexed { index, period ->
            FilterChip(
                selected = pager.currentPage == index,
                onClick = { scope.launch { pager.animateScrollToPage(index) } },
                modifier = Modifier.weight(1f),
                label = { Text(period.label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
            )
        }
    }
    HorizontalPager(state = pager, verticalAlignment = Alignment.Top) { page ->
        val period = periods[page]
        val window = windows[page]
        val bars = remember(period, today, window, daily) { studyBars(period, today, window, daily) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (browseHistory) {
                    IconButton(onClick = { windows = windows.copyOf().also { it[page]++ } }) {
                        Icon(FocusIcons.Previous, "前の期間")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(periodLabel(bars.first().start, bars.last().end), style = MaterialTheme.typography.labelMedium)
                    Text("合計 ${formatExactStudyTime(bars.sumOf { it.millis })}",
                        style = MaterialTheme.typography.titleLarge)
                }
                if (browseHistory) {
                    IconButton(onClick = { windows = windows.copyOf().also { it[page]-- } }, enabled = window > 0) {
                        Icon(FocusIcons.Next, "次の期間")
                    }
                }
            }
            StudyBars(bars, period, today, onSelect = { selected = it })
        }
    }
    selected?.let { bar ->
        StudyTimeDialog(periodLabel(bar.start, bar.end), bar.millis) { selected = null }
    }
}

@Composable
private fun StudyBars(bars: List<StudyBar>, period: StudyPeriod, today: LocalDate, onSelect: (StudyBar) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val maximum = bars.maxOf { it.millis }
    val hours = maximum >= 3_600_000
    val divisor = if (hours) 3_600_000.0 else 60_000.0
    val axisFormat = remember { DecimalFormat("0.##") }
    val height = 86.dp
    Text(if (hours) "時間" else "分", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Column(Modifier.height(height), verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End) {
            val ticks = if (maximum > 0) listOf(maximum.toDouble(), maximum / 2.0, 0.0) else listOf(0.0)
            ticks.forEach { value ->
                if (maximum == 0L) Spacer(Modifier.weight(1f))
                val scaled = value / divisor
                Text(if (scaled > 0 && scaled < 0.005) "<0.01" else axisFormat.format(scaled),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
        }
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().height(height), verticalArrangement =
                if (maximum == 0L) Arrangement.Bottom else Arrangement.SpaceBetween) {
                repeat(if (maximum == 0L) 1 else 3) { HorizontalDivider(color = colors.outlineVariant) }
            }
            Row(Modifier.fillMaxWidth()) {
                bars.forEach { bar ->
                    val current = today in bar.start..bar.end
                    Column(
                        Modifier.weight(1f)
                            .clickable(onClickLabel = "学習時間を表示") { onSelect(bar) }
                            .semantics { contentDescription = "${periodLabel(bar.start, bar.end)} ${formatExactStudyTime(bar.millis)}" },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomCenter) {
                            if (bar.millis > 0) {
                                Box(Modifier.fillMaxWidth(0.58f)
                                    .height((height * (bar.millis.toDouble() / maximum).toFloat()).coerceAtLeast(2.dp))
                                    .background(if (current) StudyBlue else colors.secondaryContainer,
                                        RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
                            }
                        }
                        val label = when (period) {
                            StudyPeriod.DAY -> studyWeekdays[bar.start.dayOfWeek.value - 1]
                            StudyPeriod.WEEK -> "${bar.start.monthValue}/${bar.start.dayOfMonth}"
                            StudyPeriod.MONTH -> "${bar.start.monthValue}月"
                        }
                        Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall,
                            color = if (current) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (maximum == 0L) Text("この期間の記録はまだありません", style = MaterialTheme.typography.bodySmall)
}

internal fun periodLabel(start: LocalDate, end: LocalDate): String {
    val first = "${start.year}/${start.monthValue}/${start.dayOfMonth}"
    return if (start == end) first else first + " – " +
        if (start.year == end.year) "${end.monthValue}/${end.dayOfMonth}"
        else "${end.year}/${end.monthValue}/${end.dayOfMonth}"
}

private fun formatExactStudyTime(millis: Long): String = when {
    millis in 1..999 -> "1秒未満"
    millis >= 3_600_000 -> "${formatStudyTime(millis)}${millis / 1_000 % 60}秒"
    else -> formatStudyTime(millis)
}

@Composable
internal fun StudyTimeDialog(title: String, millis: Long, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { Text("学習時間  ${formatExactStudyTime(millis)}") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } })
}
