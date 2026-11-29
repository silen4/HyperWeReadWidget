package com.hyperweread.widget

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties

data class WidgetConfig(
    val dailyGoalMinutes: Int = DEFAULT_DAILY_GOAL_MINUTES,
    val compatTopInsetDp: Int = DEFAULT_COMPAT_TOP_INSET_DP
) {
    companion object {
        const val DEFAULT_DAILY_GOAL_MINUTES = 30
        const val DEFAULT_COMPAT_TOP_INSET_DP = 14
    }
}

/**
 * 基于内部私有文件存储打卡目标与兼容版微调边距配置。
 */
object WidgetConfigStore {

    private const val FILE_NAME = "widget_config.properties"
    private const val KEY_DAILY_GOAL = "daily_goal_minutes"
    private const val KEY_COMPAT_TOP_INSET = "compat_top_inset_dp"

    fun load(context: Context): WidgetConfig {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) {
            return WidgetConfig()
        }
        val props = Properties()
        return try {
            FileInputStream(file).use { props.load(it) }
            val goal = props.getProperty(KEY_DAILY_GOAL)?.toIntOrNull()?.coerceIn(1, 600)
                ?: WidgetConfig.DEFAULT_DAILY_GOAL_MINUTES
            val topInset = props.getProperty(KEY_COMPAT_TOP_INSET)?.toIntOrNull()?.coerceIn(0, 40)
                ?: WidgetConfig.DEFAULT_COMPAT_TOP_INSET_DP
            WidgetConfig(
                dailyGoalMinutes = goal,
                compatTopInsetDp = topInset
            )
        } catch (_: Exception) {
            WidgetConfig()
        }
    }

    fun save(context: Context, config: WidgetConfig) {
        val file = File(context.filesDir, FILE_NAME)
        val props = Properties().apply {
            setProperty(KEY_DAILY_GOAL, config.dailyGoalMinutes.coerceIn(1, 600).toString())
            setProperty(KEY_COMPAT_TOP_INSET, config.compatTopInsetDp.coerceIn(0, 40).toString())
        }
        FileOutputStream(file).use { out ->
            props.store(out, "HyperWeReadWidget Config")
        }
    }
}
