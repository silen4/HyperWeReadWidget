package com.hyperweread.widget

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService

/**
 * 通过系统通知使用权 + MediaSessionManager 精准监听微信读书听书会话：
 * 1. 仅在真正处于 STATE_PLAYING 时记录播放区间；
 * 2. 无论从 App 内、锁屏还是蓝牙耳机操作，小部件播放/暂停按钮都能实时动画同步。
 */
class WeReadMediaListenerService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            refreshControllers(controllers)
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val isPlaying = state?.state == PlaybackState.STATE_PLAYING
            updatePlayingState(isPlaying)
        }

        override fun onSessionDestroyed() {
            detachController()
            updatePlayingState(false)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isServiceConnected = true
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        sessionManager = manager
        if (manager != null) {
            val component = ComponentName(this, WeReadMediaListenerService::class.java)
            try {
                manager.addOnActiveSessionsChangedListener(sessionsListener, component)
                refreshControllers(manager.getActiveSessions(component))
            } catch (_: SecurityException) {
                isServiceConnected = false
            }
        }
    }

    override fun onListenerDisconnected() {
        sessionManager?.let { manager ->
            try {
                manager.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (_: Exception) {
            }
        }
        sessionManager = null
        detachController()
        isServiceConnected = false
        updatePlayingState(false)
        super.onListenerDisconnected()
    }

    private fun refreshControllers(controllers: List<MediaController>?) {
        val target = controllers?.firstOrNull { it.packageName == WeReadUsageTracker.WEREAD_PACKAGE }
        val current = weReadController
        if (current?.sessionToken != target?.sessionToken) {
            detachController()
            if (target != null) {
                target.registerCallback(controllerCallback)
                weReadController = target
            }
        }
        val isPlaying = target?.playbackState?.state == PlaybackState.STATE_PLAYING
        updatePlayingState(isPlaying)
    }

    private fun detachController() {
        val prev = weReadController
        weReadController = null
        if (prev != null) {
            try {
                prev.unregisterCallback(controllerCallback)
            } catch (_: Exception) {
            }
        }
    }

    private fun updatePlayingState(isPlaying: Boolean) {
        val changed = weReadPlaying != isPlaying
        weReadPlaying = isPlaying

        if (isPlaying) {
            AudioSessionStore.onPlaybackStarted(this)
            if (changed) {
                WeReadWidgetProvider.animatePlayButtonState(this, true)
            }
        } else {
            val savedSession = AudioSessionStore.onPlaybackStopped(this)
            if (changed) {
                WeReadWidgetProvider.animatePlayButtonState(this, false)
            }
            if (savedSession) {
                WeReadWidgetProvider.refreshAll(this)
            }
        }
    }

    companion object {
        @Volatile
        var isServiceConnected: Boolean = false
            private set

        @Volatile
        private var weReadController: MediaController? = null

        @Volatile
        private var weReadPlaying: Boolean = false

        fun hasActiveWeReadController(): Boolean = weReadController != null

        fun isWeReadPlaying(): Boolean = weReadPlaying

        fun toggleDirectPlayback(): Boolean {
            val controller = weReadController ?: return false
            return try {
                if (weReadPlaying) {
                    controller.transportControls.pause()
                } else {
                    controller.transportControls.play()
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
