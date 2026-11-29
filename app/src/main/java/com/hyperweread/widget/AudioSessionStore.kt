package com.hyperweread.widget

import android.content.Context
import android.provider.Settings
import java.io.File

/**
 * 持久化记录微信读书（com.tencent.weread）的真实音频播放时间段（仅 STATE_PLAYING），用于精准合并听书时长。
 */
object AudioSessionStore {

    private const val FILE_NAME = "weread_audio_sessions.txt"
    private const val RETENTION_MS = 14L * 24L * 60L * 60L * 1000L

    @Volatile
    private var activeStartMillis: Long = 0L

    fun isNotificationAccessEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.split(':').any { it.contains(context.packageName) }
    }

    @Synchronized
    fun onPlaybackStarted(context: Context, now: Long = System.currentTimeMillis()) {
        if (activeStartMillis == 0L) {
            activeStartMillis = now
        }
    }

    @Synchronized
    fun onPlaybackStopped(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val start = activeStartMillis
        activeStartMillis = 0L
        if (start <= 0L || now <= start) {
            return false
        }

        val sessions = loadRawIntervals(context).toMutableList()
        sessions.add(start..now)
        savePrunedIntervals(context, sessions, now)
        return true
    }

    @Synchronized
    fun getIntervalsInRange(
        context: Context,
        rangeStart: Long,
        rangeEnd: Long,
        includeActive: Boolean
    ): List<LongRange> {
        if (rangeEnd <= rangeStart) return emptyList()

        val result = mutableListOf<LongRange>()
        for (interval in loadRawIntervals(context)) {
            if (interval.last > rangeStart && interval.first < rangeEnd) {
                val clampedStart = interval.first.coerceAtLeast(rangeStart)
                val clampedEnd = interval.last.coerceAtMost(rangeEnd)
                if (clampedEnd > clampedStart) {
                    result.add(clampedStart..clampedEnd)
                }
            }
        }

        val currentStart = activeStartMillis
        if (includeActive && currentStart > 0L && rangeEnd > currentStart) {
            val clampedStart = currentStart.coerceAtLeast(rangeStart)
            if (rangeEnd > clampedStart) {
                result.add(clampedStart..rangeEnd)
            }
        }

        return result
    }

    private fun loadRawIntervals(context: Context): List<LongRange> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()

        val list = mutableListOf<LongRange>()
        file.forEachLine { line ->
            val parts = line.trim().split(',')
            if (parts.size == 2) {
                val start = parts[0].toLongOrNull()
                val end = parts[1].toLongOrNull()
                if (start != null && end != null && end > start) {
                    list.add(start..end)
                }
            }
        }
        return list
    }

    private fun savePrunedIntervals(context: Context, intervals: List<LongRange>, now: Long) {
        val cutoff = now - RETENTION_MS
        val kept = intervals.filter { it.last >= cutoff }
        val file = File(context.filesDir, FILE_NAME)
        val content = kept.joinToString("\n") { "${it.first},${it.last}" }
        file.writeText(if (content.isEmpty()) "" else "$content\n")
    }
}
