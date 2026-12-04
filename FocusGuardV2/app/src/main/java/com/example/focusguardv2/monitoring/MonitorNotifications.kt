package com.example.focusguardv2.monitoring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import com.example.focusguardv2.MainActivity
import com.example.focusguardv2.R

class MonitorNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var warningSound: MediaPlayer? = null

    init {
        manager.createNotificationChannel(NotificationChannel(SERVICE_CHANNEL, "監視状態", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(WARNING_CHANNEL, "勉強中の警告", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "非許可アプリの連続使用が25秒に達した際の警告"
            enableVibration(true)
        })
    }

    fun canWarn(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(WARNING_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun openApp() = PendingIntent.getActivity(context, 0,
        Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun ongoing(): Notification {
        val stop = PendingIntent.getService(context, 1,
            Intent(context, MonitoringService::class.java).setAction(MonitoringService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(context, SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle("${context.getString(R.string.app_name)} · 学習モード中")
            .setContentText("非許可アプリを25秒続けて使うと警告します")
            .setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "勉強終了", stop).build())
            .build()
    }

    fun warn(packageName: String) {
        manager.notify(WARNING_ID, Notification.Builder(context, WARNING_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle("勉強に戻りましょう")
            .setContentText("非許可アプリの使用が25秒続きました")
            .setStyle(Notification.BigTextStyle().bigText("非許可アプリの連続使用が25秒に達しました。\n検出: $packageName"))
            .setContentIntent(openApp()).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER).build())
    }

    fun clearWarning() = manager.cancel(WARNING_ID)

    fun startWarningSound() {
        if (warningSound != null) return
        try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val sound = MediaPlayer.create(context, R.raw.study_warning, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)
            if (sound == null) {
                Log.w("FocusGuard", "Warning audio could not be prepared")
                return
            }
            warningSound = sound
            sound.setOnErrorListener { player, what, extra ->
                Log.w("FocusGuard", "Warning audio error: $what/$extra")
                if (warningSound === player) stopWarningSound()
                true
            }
            sound.isLooping = true
            sound.start()
        } catch (error: RuntimeException) {
            Log.w("FocusGuard", "Warning sound unavailable: ${error.javaClass.simpleName}")
            stopWarningSound()
        }
    }

    fun stopWarningSound() {
        try {
            warningSound?.release()
        } catch (error: RuntimeException) {
            Log.w("FocusGuard", "Warning sound stop failed: ${error.javaClass.simpleName}")
        } finally {
            warningSound = null
        }
    }

    companion object {
        const val SERVICE_ID = 10
        const val WARNING_ID = 11
        const val SERVICE_CHANNEL = "focus_monitor"
        const val WARNING_CHANNEL = "focus_warning"
    }
}
