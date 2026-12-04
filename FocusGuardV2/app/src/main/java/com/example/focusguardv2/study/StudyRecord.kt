package com.example.focusguardv2.study

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal const val ACHIEVEMENT_MILLIS = 600_000L

data class StudySummary(
    val weekStart: LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
    val todayIndex: Int = 0,
    val weekMillis: List<Long> = List(7) { 0L },
    val points: Long = 0,
    val completedSessions: Long = 0,
    val streak: Int = 0,
    val totalMillis: Long = 0,
    val history: List<StudyDay> = emptyList(),
    val weeklyGoalMinutes: Int = 0,
    val checkpointElapsedMillis: Long? = null,
) {
    val todayMillis: Long get() = weekMillis[todayIndex]
}

internal data class StudyResult(
    val durationMillis: Long,
    val todayMillis: Long,
    val earnedPoints: Long,
)

internal data class StudyProgress(
    val nextPointMillis: Long,
    val todayRemainingMillis: Long,
    val sessionRemainingMillis: Long,
)

internal fun studyProgress(totalMillis: Long, todayMillis: Long, sessionMillis: Long) = StudyProgress(
    nextPointMillis = ACHIEVEMENT_MILLIS - totalMillis % ACHIEVEMENT_MILLIS,
    todayRemainingMillis = (ACHIEVEMENT_MILLIS - todayMillis).coerceAtLeast(0),
    sessionRemainingMillis = (ACHIEVEMENT_MILLIS - sessionMillis).coerceAtLeast(0),
)

data class StudyDay(val date: LocalDate, val millis: Long)

internal data class StudyCredit(val days: Map<LocalDate, Long>, val sessionAchieved: Boolean = false)

/** Only the running service holds a session. Persisted records never contain a running timer. */
internal class StudySession(val startElapsedMillis: Long) {
    var lastElapsedMillis = startElapsedMillis
        private set
    private var sessionMillis = 0L

    fun checkpoint(elapsedMillis: Long, wallTime: Instant, zone: ZoneId): StudyCredit {
        val delta = elapsedMillis - lastElapsedMillis
        if (delta <= 0) return StudyCredit(emptyMap())
        lastElapsedMillis = elapsedMillis
        val previousDuration = sessionMillis
        sessionMillis += delta
        val start = wallTime.minusMillis(delta)
        var cursor = start
        val days = mutableMapOf<LocalDate, Long>()
        while (cursor < wallTime) {
            val day = cursor.atZone(zone).toLocalDate()
            val nextDay = day.plusDays(1).atStartOfDay(zone).toInstant()
            val end = minOf(nextDay, wallTime)
            days[day] = end.toEpochMilli() - cursor.toEpochMilli()
            cursor = end
        }
        return StudyCredit(days, previousDuration < ACHIEVEMENT_MILLIS && sessionMillis >= ACHIEVEMENT_MILLIS)
    }
}

internal class StudyRecord(
    val dailyMillis: MutableMap<LocalDate, Long> = mutableMapOf(),
    var completedSessions: Long = 0,
) {
    fun add(credit: StudyCredit) {
        credit.days.forEach { (day, millis) -> dailyMillis[day] = dailyMillis.getOrDefault(day, 0L) + millis }
        if (credit.sessionAchieved) completedSessions++
    }

    fun summary(today: LocalDate): StudySummary {
        val total = dailyMillis.values.sum()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        var day = if (achieved(today)) today else today.minusDays(1)
        var streak = 0
        while (achieved(day)) {
            streak++
            day = day.minusDays(1)
        }
        return StudySummary(
            weekStart = monday,
            todayIndex = today.dayOfWeek.value - 1,
            weekMillis = List(7) { dailyMillis.getOrDefault(monday.plusDays(it.toLong()), 0L) },
            points = total / ACHIEVEMENT_MILLIS,
            completedSessions = completedSessions,
            streak = streak,
            totalMillis = total,
            history = dailyMillis.entries.sortedByDescending { it.key }.map { StudyDay(it.key, it.value) },
        )
    }

    private fun achieved(day: LocalDate) = dailyMillis.getOrDefault(day, 0L) >= ACHIEVEMENT_MILLIS
}
