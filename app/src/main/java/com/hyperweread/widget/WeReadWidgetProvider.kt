package com.hyperweread.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

/**
 * 澎湃OS 2×2 微信读书小部件（主卡片，声明 miuiWidget 以对齐原生尺寸与圆角）。
 */
open class WeReadWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_MIUI_WIDGET_UPDATE,
            ACTION_REFRESH -> refreshAll(context)

            ACTION_PLAY_PAUSE -> {
                val pendingResult = goAsync()
                WeReadController.togglePlayPause(
                    context = context,
                    onStateChanged = { isPlaying ->
                        animatePlayButtonState(context, isPlaying)
                    },
                    onComplete = {
                        pendingResult.finish()
                    }
                )
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val isCompat = this is WeReadCompatWidgetProvider
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId, isCompat)
        }
    }

    companion object {
        const val ACTION_MIUI_WIDGET_UPDATE = "miui.appwidget.action.APPWIDGET_UPDATE"
        const val ACTION_PLAY_PAUSE = "com.hyperweread.widget.ACTION_PLAY_PAUSE"
        const val ACTION_REFRESH = "com.hyperweread.widget.ACTION_REFRESH"

        private val CELL_IDS = intArrayOf(
            R.id.cell_day_0,
            R.id.cell_day_1,
            R.id.cell_day_2,
            R.id.cell_day_3,
            R.id.cell_day_4,
            R.id.cell_day_5,
            R.id.cell_day_6
        )

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            refreshProvider(context, manager, WeReadWidgetProvider::class.java, isCompat = false)
            refreshProvider(context, manager, WeReadCompatWidgetProvider::class.java, isCompat = true)
        }

        fun animatePlayButtonState(context: Context, isPlaying: Boolean) {
            val manager = AppWidgetManager.getInstance(context)
            animateProviderButton(
                context,
                manager,
                WeReadWidgetProvider::class.java,
                R.layout.widget_weread_2x2,
                isPlaying
            )
            animateProviderButton(
                context,
                manager,
                WeReadCompatWidgetProvider::class.java,
                R.layout.widget_weread_2x2_compat,
                isPlaying
            )
        }

        private fun refreshProvider(
            context: Context,
            manager: AppWidgetManager,
            providerClass: Class<out AppWidgetProvider>,
            isCompat: Boolean
        ) {
            val ids = manager.getAppWidgetIds(ComponentName(context, providerClass))
            for (id in ids) {
                updateWidget(context, manager, id, isCompat)
            }
        }

        private fun animateProviderButton(
            context: Context,
            manager: AppWidgetManager,
            providerClass: Class<out AppWidgetProvider>,
            layoutRes: Int,
            isPlaying: Boolean
        ) {
            val ids = manager.getAppWidgetIds(ComponentName(context, providerClass))
            if (ids.isEmpty()) return

            val partialViews = RemoteViews(context.packageName, layoutRes).apply {
                setDisplayedChild(R.id.play_pause_flipper, if (isPlaying) 1 else 0)
            }
            manager.partiallyUpdateAppWidget(ids, partialViews)
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            isCompat: Boolean
        ) {
            val layoutRes = if (isCompat) R.layout.widget_weread_2x2_compat else R.layout.widget_weread_2x2
            val views = RemoteViews(context.packageName, layoutRes)
            val config = WidgetConfigStore.load(context)
            val usage = WeReadUsageTracker.getWeeklyMinutes(context)

            if (isCompat) {
                val topInsetPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    config.compatTopInsetDp.toFloat(),
                    context.resources.displayMetrics
                ).toInt()
                views.setViewPadding(R.id.compat_outer_frame, 0, topInsetPx, 0, 0)
            }

            views.setTextViewText(R.id.tv_week_minutes, formatMinutesText(usage.weekTotalMinutes))

            val avgText = if (usage.hasPermission) {
                val elapsedDays = (usage.todayIndex + 1).coerceIn(1, 7)
                val dailyAvg = usage.weekTotalMinutes / elapsedDays
                "日均阅读 $dailyAvg 分钟"
            } else {
                context.getString(R.string.need_usage_permission)
            }
            views.setTextViewText(R.id.tv_daily_avg, avgText)

            for (day in 0..6) {
                val reachedGoal = usage.hasPermission && usage.dailyMinutes[day] >= config.dailyGoalMinutes
                views.setViewVisibility(
                    CELL_IDS[day],
                    if (reachedGoal) View.VISIBLE else View.INVISIBLE
                )
            }

            val isPlaying = WeReadController.isLikelyPlaying(context)
            views.setDisplayedChild(R.id.play_pause_flipper, if (isPlaying) 1 else 0)

            views.setOnClickPendingIntent(
                R.id.btn_play_pause,
                actionPendingIntent(context, ACTION_PLAY_PAUSE, 101)
            )

            val infoIntent = if (usage.hasPermission) {
                actionPendingIntent(context, ACTION_REFRESH, 102)
            } else {
                val settingsIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                PendingIntent.getActivity(
                    context,
                    100,
                    settingsIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            views.setOnClickPendingIntent(R.id.left_info_container, infoIntent)
            views.setOnClickPendingIntent(R.id.tv_daily_avg, infoIntent)
            views.setOnClickPendingIntent(
                R.id.grid_container,
                actionPendingIntent(context, ACTION_REFRESH, 103)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun formatMinutesText(minutes: Int): CharSequence {
            val text = "$minutes\u2009分钟"
            val unitStart = text.indexOf("分钟")
            return SpannableString(text).apply {
                setSpan(
                    RelativeSizeSpan(0.52f),
                    unitStart,
                    text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        private fun actionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, WeReadWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
