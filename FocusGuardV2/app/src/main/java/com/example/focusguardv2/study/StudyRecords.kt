package com.example.focusguardv2.study

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** App-local records shared by the service and home screen in the same process. */
internal object StudyRecords {
    private const val DAY_PREFIX = "day:"
    private const val SESSIONS = "completed_sessions"
    private const val WEEKLY_GOAL = "weekly_goal_minutes"
    private lateinit var preferences: SharedPreferences
    private lateinit var record: StudyRecord
    private var weeklyGoal = 0
    private var checkpointElapsedMillis: Long? = null
    private val mutable = MutableStateFlow(StudySummary())
    val summary = mutable.asStateFlow()
    private val result = MutableStateFlow<StudyResult?>(null)
    val latestResult = result.asStateFlow()

    @Synchronized fun initialize(context: Context) {
        if (::preferences.isInitialized) return
        preferences = context.getSharedPreferences("study_records", Context.MODE_PRIVATE)
        val days = preferences.all.mapNotNull { (key, value) ->
            val millis = value as? Long ?: return@mapNotNull null
            if (!key.startsWith(DAY_PREFIX) || millis <= 0) return@mapNotNull null
            val date = runCatching { LocalDate.parse(key.removePrefix(DAY_PREFIX)) }.getOrNull()
            date?.let { it to millis }
        }.toMap().toMutableMap()
        record = StudyRecord(days, preferences.getLong(SESSIONS, 0))
        weeklyGoal = preferences.getInt(WEEKLY_GOAL, 0)
        refresh()
    }

    @Synchronized fun refresh() {
        mutable.value = record.summary(LocalDate.now()).copy(
            weeklyGoalMinutes = weeklyGoal, checkpointElapsedMillis = checkpointElapsedMillis,
        )
    }

    @Synchronized fun setWeeklyGoal(minutes: Int) {
        require(minutes in 0..10_080)
        weeklyGoal = minutes
        preferences.edit().putInt(WEEKLY_GOAL, minutes).apply()
        refresh()
    }

    @Synchronized fun begin(elapsedMillis: Long) {
        result.value = null
        checkpointElapsedMillis = elapsedMillis
        refresh()
    }

    @Synchronized fun finish(session: StudySession, elapsedMillis: Long, startingPoints: Long?) {
        checkpoint(session, elapsedMillis)
        checkpointElapsedMillis = null
        refresh()
        val final = summary.value
        if (startingPoints != null) {
            result.value = StudyResult((elapsedMillis - session.startElapsedMillis).coerceAtLeast(0),
                final.todayMillis, (final.points - startingPoints).coerceAtLeast(0))
        }
    }

    fun dismissResult() {
        result.value = null
    }

    @Synchronized fun checkpoint(session: StudySession, elapsedMillis: Long) {
        val credit = session.checkpoint(elapsedMillis, Instant.now(), ZoneId.systemDefault())
        if (credit.days.isEmpty()) return
        record.add(credit)
        val editor = preferences.edit()
        credit.days.keys.forEach { day -> editor.putLong(DAY_PREFIX + day, record.dailyMillis.getValue(day)) }
        if (credit.sessionAchieved) editor.putLong(SESSIONS, record.completedSessions)
        editor.apply()
        checkpointElapsedMillis = elapsedMillis
        refresh()
    }
}
