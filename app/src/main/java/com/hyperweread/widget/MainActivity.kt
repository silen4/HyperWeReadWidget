package com.hyperweread.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

/**
 * 轻量配置页：用于授予使用情况统计与通知监听权限、预览本周每天阅读分钟数、配置打卡达标时长及兼容版顶部微调边距。
 */
class MainActivity : Activity() {

    private lateinit var tvPermissionStatus: TextView
    private lateinit var tvNotifPermissionStatus: TextView
    private lateinit var tvWeeklyPreview: TextView
    private lateinit var etDailyGoal: EditText
    private lateinit var etCompatTopInset: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvPermissionStatus = findViewById(R.id.tv_permission_status)
        tvNotifPermissionStatus = findViewById(R.id.tv_notif_permission_status)
        tvWeeklyPreview = findViewById(R.id.tv_weekly_preview)
        etDailyGoal = findViewById(R.id.et_daily_goal)
        etCompatTopInset = findViewById(R.id.et_compat_top_inset)

        loadConfigIntoInputs()

        findViewById<Button>(R.id.btn_grant_usage).setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        findViewById<Button>(R.id.btn_grant_notif).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        findViewById<Button>(R.id.btn_pin_widget).setOnClickListener {
            requestPinWidget()
        }

        findViewById<Button>(R.id.btn_save_refresh).setOnClickListener {
            saveConfigFromInputs()
            triggerWidgetRefresh()
            refreshUsagePreview()
            Toast.makeText(this, "已保存并刷新桌面小部件", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btn_test_play).setOnClickListener {
            WeReadController.togglePlayPause(
                context = this,
                onStateChanged = { isPlaying ->
                    WeReadWidgetProvider.animatePlayButtonState(this, isPlaying)
                }
            )
            Toast.makeText(this, "已发送播放/暂停指令到微信读书", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUsagePreview()
        triggerWidgetRefresh()
    }

    private fun loadConfigIntoInputs() {
        val config = WidgetConfigStore.load(this)
        etDailyGoal.setText(config.dailyGoalMinutes.toString())
        etCompatTopInset.setText(config.compatTopInsetDp.toString())
    }

    private fun saveConfigFromInputs() {
        val goal = etDailyGoal.text.toString().trim().toIntOrNull()
            ?.coerceIn(1, 600)
            ?: WidgetConfig.DEFAULT_DAILY_GOAL_MINUTES
        val topInset = etCompatTopInset.text.toString().trim().toIntOrNull()
            ?.coerceIn(0, 40)
            ?: WidgetConfig.DEFAULT_COMPAT_TOP_INSET_DP
        WidgetConfigStore.save(
            this,
            WidgetConfig(
                dailyGoalMinutes = goal,
                compatTopInsetDp = topInset
            )
        )
    }

    private fun refreshUsagePreview() {
        val hasUsage = WeReadUsageTracker.hasUsagePermission(this)
        val hasNotif = AudioSessionStore.isNotificationAccessEnabled(this)

        tvPermissionStatus.text = if (hasUsage) {
            "使用情况权限（亮屏阅读）：已授权"
        } else {
            "使用情况权限（亮屏阅读）：未授权"
        }

        tvNotifPermissionStatus.text = when {
            !hasNotif -> "通知使用权（听书计时+同步）：未授权"
            WeReadMediaListenerService.isWeReadPlaying() -> "通知使用权（听书计时+同步）：已授权 · 听书播放中"
            WeReadMediaListenerService.hasActiveWeReadController() -> "通知使用权（听书计时+同步）：已授权 · 媒体会话就绪"
            else -> "通知使用权（听书计时+同步）：已授权"
        }

        val usage = WeReadUsageTracker.getWeeklyMinutes(this)
        if (!usage.hasPermission) {
            tvWeeklyPreview.text = "请至少开启「使用情况访问权限」和「通知使用权」，小部件将自动合并统计亮屏阅读与后台听书时长。"
            return
        }

        val dayLabels = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        val details = dayLabels.indices.joinToString("  ") { i ->
            "${dayLabels[i]} ${usage.dailyMinutes[i]}m"
        }
        val elapsedDays = (usage.todayIndex + 1).coerceIn(1, 7)
        val avg = usage.weekTotalMinutes / elapsedDays
        tvWeeklyPreview.text = "本周累计 ${usage.weekTotalMinutes} 分钟 · 日均 $avg 分钟\n$details"
    }

    private fun triggerWidgetRefresh() {
        val intent = Intent(this, WeReadWidgetProvider::class.java).apply {
            action = WeReadWidgetProvider.ACTION_REFRESH
        }
        sendBroadcast(intent)
    }

    private fun requestPinWidget() {
        val manager = AppWidgetManager.getInstance(this)
        if (manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(this, WeReadCompatWidgetProvider::class.java)
            val sent = manager.requestPinAppWidget(provider, null, null)
            if (sent) {
                Toast.makeText(
                    this,
                    "请在桌面确认添加；也可在桌面手动添加 -> 支持小部件应用 -> 全部 -> 底部“安卓小部件”",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
        }
        Toast.makeText(
            this,
            "请在桌面双指捏合 -> 添加小部件 -> 支持小部件应用 -> 全部 -> 最底部“安卓小部件”中添加",
            Toast.LENGTH_LONG
        ).show()
    }
}
