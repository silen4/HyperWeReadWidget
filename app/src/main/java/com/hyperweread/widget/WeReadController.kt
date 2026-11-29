package com.hyperweread.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast

/**
 * 封装对微信读书的后台听书播放/暂停控制（优先使用 MediaController 直控，回退至标准媒体按键）。
 */
object WeReadController {

    private const val AUDIO_BUTTON_RECEIVER = "com.tencent.weread.audio.controller.AudioButtonReceiver"
    private const val PAUSE_GRACE_MS = 3000L
    private const val FIRST_CHECK_DELAY_MS = 450L
    private const val SECOND_CHECK_DELAY_MS = 750L
    private const val RECONCILE_DELAY_MS = 600L

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var lastPausedAtMillis: Long = 0L

    fun isRawAudioActive(context: Context): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return audioManager?.isMusicActive == true
    }

    /**
     * 优先读取微信读书精准的 MediaSession 状态；未连接监听服务时回退到 AudioManager 并过滤 3 秒尾音。
     */
    fun isLikelyPlaying(context: Context): Boolean {
        if (WeReadMediaListenerService.isServiceConnected && WeReadMediaListenerService.hasActiveWeReadController()) {
            return WeReadMediaListenerService.isWeReadPlaying()
        }
        val elapsedSincePause = SystemClock.elapsedRealtime() - lastPausedAtMillis
        if (lastPausedAtMillis > 0L && elapsedSincePause in 0L until PAUSE_GRACE_MS) {
            return false
        }
        return isRawAudioActive(context)
    }

    /**
     * 切换微信读书听书播放/暂停状态，并通过回调同步真实播放状态。
     */
    fun togglePlayPause(
        context: Context,
        onStateChanged: (isPlaying: Boolean) -> Unit,
        onComplete: () -> Unit = {}
    ) {
        val appContext = context.applicationContext
        mainHandler.removeCallbacksAndMessages(null)

        // 优先走微信读书 MediaController 直控：零其他应用干扰、无 Audio HAL 延迟
        if (WeReadMediaListenerService.isServiceConnected && WeReadMediaListenerService.hasActiveWeReadController()) {
            val wasPlaying = WeReadMediaListenerService.isWeReadPlaying()
            onStateChanged(!wasPlaying)
            WeReadMediaListenerService.toggleDirectPlayback()
            mainHandler.postDelayed({
                onStateChanged(WeReadMediaListenerService.isWeReadPlaying())
                onComplete()
            }, RECONCILE_DELAY_MS)
            return
        }

        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val wasPlaying = isLikelyPlaying(appContext)
        if (wasPlaying) {
            lastPausedAtMillis = SystemClock.elapsedRealtime()
            onStateChanged(false)
            sendPlayPauseKey(appContext, audioManager)
            mainHandler.postDelayed({ onComplete() }, 100L)
            return
        }

        lastPausedAtMillis = 0L
        onStateChanged(true)
        sendPlayPauseKey(appContext, audioManager)

        mainHandler.postDelayed({
            if (isRawAudioActive(appContext)) {
                onComplete()
                return@postDelayed
            }

            sendExplicitAudioButtonBroadcast(appContext)
            mainHandler.postDelayed({
                if (isRawAudioActive(appContext)) {
                    onComplete()
                } else {
                    onStateChanged(false)
                    Toast.makeText(
                        appContext,
                        "微信读书未在后台运行，请先开启一次听书并建议在后台加锁",
                        Toast.LENGTH_SHORT
                    ).show()
                    onComplete()
                }
            }, SECOND_CHECK_DELAY_MS)
        }, FIRST_CHECK_DELAY_MS)
    }

    private fun sendPlayPauseKey(context: Context, audioManager: AudioManager?) {
        if (audioManager != null) {
            val eventTime = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
            )
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
            )
        } else {
            sendExplicitAudioButtonBroadcast(context)
        }
    }

    private fun sendExplicitAudioButtonBroadcast(context: Context) {
        val receiver = ComponentName(WeReadUsageTracker.WEREAD_PACKAGE, AUDIO_BUTTON_RECEIVER)
        val eventTime = SystemClock.uptimeMillis()
        dispatchMediaKeyBroadcast(
            context,
            receiver,
            KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        )
        dispatchMediaKeyBroadcast(
            context,
            receiver,
            KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        )
    }

    private fun dispatchMediaKeyBroadcast(context: Context, receiver: ComponentName, keyEvent: KeyEvent) {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            component = receiver
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(Intent.EXTRA_KEY_EVENT, keyEvent)
        }
        try {
            context.sendBroadcast(intent)
        } catch (_: Exception) {
            // 微信读书未安装或系统限制广播时忽略
        }
    }
}
