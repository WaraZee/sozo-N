package com.example.focusguardv2.study

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

internal enum class StudyPeriod(val label: String) {
    DAY("日別"), WEEK("週別"), MONTH("月別");

    fun shift(date: LocalDate, count: Long): LocalDate = when (this) {
        DAY -> date.plusDays(count)
        WEEK -> date.plusWeeks(count)
        MONTH -> date.plusMonths(count)
    }

    fun start(date: LocalDate): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        MONTH -> date.withDayOfMonth(1)
    }
}

internal data class StudyBar(val start: LocalDate, val end: LocalDate, val millis: Long)

internal fun studyBars(
    period: StudyPeriod,
    today: LocalDate,
    pastWindows: Int,
    dailyMillis: Map<LocalDate, Long>,
): List<StudyBar> {
    val latestStart = if (period == StudyPeriod.DAY) StudyPeriod.WEEK.start(today)
        else period.shift(period.start(today), -6)
    val windowStart = period.shift(latestStart, -7L * pastWindows)
    return List(7) { index ->
        val start = period.shift(windowStart, index.toLong())
        val next = period.shift(start, 1)
        var day = start
        var millis = 0L
        while (day < next) {
            millis += dailyMillis[day] ?: 0L
            day = day.plusDays(1)
        }
        StudyBar(start, next.minusDays(1), millis)
    }
}
