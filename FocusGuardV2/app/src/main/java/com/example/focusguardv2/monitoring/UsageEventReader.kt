package com.example.focusguardv2.monitoring

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager

internal data class AppEvent(val time: Long, val type: Int, val packageName: String?, val activity: String)

/** 直近10秒を再取得して配信遅延を吸収し、重複を除く。 */
internal class UsageEventReader(private val manager: UsageStatsManager) {
    private var floor = System.currentTimeMillis()
    private var cursor = floor
    private var lastApplied = floor
    private val seen = mutableMapOf<String, Long>()

    fun read(now: Long): List<AppEvent> {
        if (now < cursor || now - cursor > 60_000) {
            floor = now
            lastApplied = now
            seen.clear()
        }
        val events = manager.queryEvents(maxOf(floor, cursor - 10_000), now)
        cursor = now
        val result = mutableListOf<AppEvent>()
        val event = UsageEvents.Event()
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(event)
            val key = "${event.timeStamp}:${event.eventType}:${event.packageName}:${event.className}"
            if (event.timeStamp < lastApplied || seen.containsKey(key)) continue
            seen[key] = event.timeStamp
            if (event.eventType in relevantTypes) result += AppEvent(event.timeStamp, event.eventType, event.packageName,
                event.className.orEmpty())
        }
        seen.entries.removeAll { it.value < now - 10_000 }
        val sorted = result.sortedBy { it.time }
        sorted.lastOrNull()?.let { lastApplied = it.time }
        return sorted
    }

    companion object {
        private val relevantTypes = setOf(UsageEvents.Event.ACTIVITY_RESUMED,
            UsageEvents.Event.ACTIVITY_PAUSED,
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN)
    }
}
