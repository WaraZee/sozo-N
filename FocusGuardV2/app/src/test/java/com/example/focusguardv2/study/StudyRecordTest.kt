package com.example.focusguardv2.study

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class StudyRecordTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val monday = LocalDate.of(2026, 11, 23)
    private val start = Instant.parse("2026-11-23T14:55:00Z")

    @Test fun graphUsesMondayAndCalendarMonthsAcrossNewYear() {
        val today = LocalDate.of(2027, 1, 4)
        val records = mapOf(
            today to 120_000L,
            today.minusDays(1) to 60_000L,
            LocalDate.of(2026, 12, 31) to 600_000L,
            LocalDate.of(2026, 12, 1) to 30_000L,
        )
        val days = studyBars(StudyPeriod.DAY, today, 0, records)
        assertEquals(today, days.first().start)
        assertEquals(listOf(120_000L, 0L, 0L, 0L, 0L, 0L, 0L), days.map { it.millis })
        val previous = studyBars(StudyPeriod.DAY, today, 1, records)
        val weeks = studyBars(StudyPeriod.WEEK, today, 0, records)
        assertEquals(LocalDate.of(2026, 12, 28), previous.first().start)
        assertEquals(previous.sumOf { it.millis }, weeks[5].millis)
        assertEquals(660_000L, weeks[5].millis)
        val months = studyBars(StudyPeriod.MONTH, today, 0, records)
        assertEquals(LocalDate.of(2026, 12, 31), months[5].end)
        assertEquals(listOf(630_000L, 180_000L), months.takeLast(2).map { it.millis })
        assertEquals(0L, studyBars(StudyPeriod.MONTH, today, 1, records).sumOf { it.millis })
    }

    @Test fun countdownsUseIndependentThresholdsAndRollOverAtEachPoint() {
        assertEquals(StudyProgress(400_000, 400_000, 500_000), studyProgress(800_000, 200_000, 100_000))
        assertEquals(StudyProgress(600_000, 0, 0), studyProgress(1_200_000, 600_000, 600_000))
    }

    @Test fun splitsAtMidnightAndCountsASessionOnlyOnce() {
        val record = StudyRecord()
        val session = StudySession(0)
        record.add(session.checkpoint(600_000, start.plusSeconds(600), zone))
        record.add(session.checkpoint(660_000, start.plusSeconds(660), zone))
        record.add(session.checkpoint(660_000, start.plusSeconds(660), zone))
        val summary = record.summary(monday.plusDays(1))
        assertEquals(listOf(300_000L, 360_000L, 0L, 0L, 0L, 0L, 0L), summary.weekMillis)
        assertEquals(660_000L, summary.weekMillis.sum())
        assertEquals(1L, summary.points)
        assertEquals(1L, summary.completedSessions)
    }

    @Test fun combinesShortSessionsAndKeepsYesterdaysStreak() {
        val record = StudyRecord(mutableMapOf(monday.minusDays(2) to 600_000L, monday.minusDays(1) to 600_000L))
        repeat(2) {
            record.add(StudySession(0).checkpoint(300_000, start, zone))
        }
        val current = record.summary(monday)
        assertEquals(3L, current.points)
        assertEquals(0L, current.completedSessions)
        assertEquals(3, current.streak)
        assertEquals(3, record.summary(monday.plusDays(1)).streak)
        assertEquals(0, record.summary(monday.plusDays(2)).streak)
    }

    @Test fun newProcessCountsOnlyItsOwnMonotonicTime() {
        val first = StudyRecord()
        first.add(StudySession(5_000).checkpoint(305_000, start, zone))
        val restored = StudyRecord(first.dailyMillis.toMutableMap(), first.completedSessions)
        restored.add(StudySession(10).checkpoint(300_010, start, zone))
        assertEquals(600_000L, restored.summary(monday).todayMillis)
        assertEquals(1L, restored.summary(monday).points)
        assertEquals(0L, restored.summary(monday).completedSessions)
    }
}
