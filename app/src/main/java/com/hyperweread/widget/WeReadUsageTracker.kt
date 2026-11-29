package com.hyperweread.widget

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.util.Calendar

data class WeeklyUsageResult(
    val hasPermission: Boolean,
    val dailyMinutes: IntArray,
    val todayIndex: Int
) {
    val todayMinutes: Int
        get() = dailyMinutes.getOrElse(todayIndex) { 0 }

    val weekTotalMinutes: Int
        get() = dailyMinutes.sum()
}

/**
 * 合并统计微信读书前台亮屏时长（UsageStatsManager）与后台听书播放时长（AudioSessionStore），并做区间去重。
 */
object WeReadUsageTracker {

    const val WEREAD_PACKAGE = "com.tencent.weread"
    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

    fun hasUsagePermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun getWeeklyMinutes(context: Context): WeeklyUsageResult {
        val now = System.currentTimeMillis()
        val weekStart = getMondayStartMillis(now)
        val todayIndex = ((now - weekStart) / MILLIS_PER_DAY).toInt().coerceIn(0, 6)

        val hasUsage = hasUsagePermission(context)
        val hasNotif = AudioSessionStore.isNotificationAccessEnabled(context)
        if (!hasUsage && !hasNotif) {
            return WeeklyUsageResult(
                hasPermission = false,
                dailyMinutes = IntArray(7),
                todayIndex = todayIndex
            )
        }

        val allIntervals = mutableListOf<LongRange>()
        if (hasUsage) {
            allIntervals.addAll(queryForegroundIntervals(context, weekStart, now))
        }
        allIntervals.addAll(
            AudioSessionStore.getIntervalsInRange(
                context = context,
                rangeStart = weekStart,
                rangeEnd = now,
                includeActive = WeReadMediaListenerService.isWeReadPlaying()
            )
        )

        val dailyMillis = LongArray(7)
        for (interval in mergeIntervals(allIntervals)) {
            accumulateAcrossDays(weekStart, interval.first, interval.last, dailyMillis)
        }

        val dailyMinutes = IntArray(7) { idx ->
            (dailyMillis[idx] / 60_000L).toInt()
        }
        return WeeklyUsageResult(
            hasPermission = true,
            dailyMinutes = dailyMinutes,
            todayIndex = todayIndex
        )
    }

    private fun queryForegroundIntervals(
        context: Context,
        weekStart: Long,
        now: Long
    ): List<LongRange> {
        val usageStatsManager =
            context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return emptyList()

        val intervals = mutableListOf<LongRange>()
        val events = usageStatsManager.queryEvents(weekStart, now)
        val event = UsageEvents.Event()
        var activeStartMillis: Long? = null

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName != WEREAD_PACKAGE) continue

            if (isForegroundEvent(event.eventType)) {
                if (activeStartMillis == null) {
                    activeStartMillis = event.timeStamp.coerceAtLeast(weekStart)
                }
            } else if (isBackgroundEvent(event.eventType)) {
                val start = activeStartMillis
                if (start != null && event.timeStamp > start) {
                    intervals.add(start..event.timeStamp)
                }
                activeStartMillis = null
            }
        }

        activeStartMillis?.let { start ->
            if (now > start) {
                intervals.add(start..now)
            }
        }
        return intervals
    }

    private fun mergeIntervals(intervals: List<LongRange>): List<LongRange> {
        if (intervals.isEmpty()) return emptyList()
        val sorted = intervals.sortedBy { it.first }
        val merged = mutableListOf(sorted[0])
        for (i in 1 until sorted.size) {
            val current = merged.last()
            val next = sorted[i]
            if (next.first <= current.last) {
                merged[merged.lastIndex] = current.first..maxOf(current.last, next.last)
            } else {
                merged.add(next)
            }
        }
        return merged
    }

    private fun isForegroundEvent(eventType: Int): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                @Suppress("DEPRECATION")
                eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
        } else {
            @Suppress("DEPRECATION")
            eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
        }
    }

    private fun isBackgroundEvent(eventType: Int): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                @Suppress("DEPRECATION")
                eventType == UsageEvents.Event.MOVE_TO_BACKGROUND
        } else {
            @Suppress("DEPRECATION")
            eventType == UsageEvents.Event.MOVE_TO_BACKGROUND
        }
    }

    private fun getMondayStartMillis(now: Long): Long {
        val cal = Calendar.getInstance().apply {
            firstDayOfWeek = Calendar.MONDAY
            timeInMillis = now
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis > now) {
            cal.add(Calendar.DAY_OF_YEAR, -7)
        }
        return cal.timeInMillis
    }

    private fun accumulateAcrossDays(
        weekStart: Long,
        startMillis: Long,
        endMillis: Long,
        dailyMillis: LongArray
    ) {
        var cursor = startMillis.coerceAtLeast(weekStart)
        val weekEnd = weekStart + 7L * MILLIS_PER_DAY
        val limitEnd = endMillis.coerceAtMost(weekEnd)

        while (cursor < limitEnd) {
            val dayIndex = ((cursor - weekStart) / MILLIS_PER_DAY).toInt()
            if (dayIndex !in 0..6) break
            val nextDayStart = weekStart + (dayIndex + 1) * MILLIS_PER_DAY
            val segmentEnd = limitEnd.coerceAtMost(nextDayStart)
            dailyMillis[dayIndex] += (segmentEnd - cursor).coerceAtLeast(0L)
            cursor = segmentEnd
        }
    }
}
