package com.example.focusguardv2.monitoring

import android.app.KeyguardManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.example.focusguardv2.network.RobotConnection
import com.example.focusguardv2.study.StudyRecords
import com.example.focusguardv2.study.StudySession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MonitoringService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session = UsageSession()
    private var studySession: StudySession? = null
    private var studyStartingPoints = 0L
    private lateinit var notifications: MonitorNotifications
    private var job: Job? = null
    private var foreground: String? = null
    private var activity: String? = null
    private var lastExternalPackage: String? = null
    private var ignoreBefore = 0L
    private var warnings = 0
    private var stopMessage = "監視は停止しています"
    private var receiverRegistered = false
    private var warningLink: RobotConnection.WarningLink? = null
    private var warningOutputActive = false
    private var foregroundMissingSince: Long? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && studySession != null) {
                ignoreBefore = System.currentTimeMillis()
                reset()
                publish("画面OFF：計測リセット")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifications = MonitorNotifications(this)
        RobotConnection.initialize(this)
        StudyRecords.initialize(this)
        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            finishMonitoring("学習モードは終了しました", showResult = intent?.action == ACTION_STOP)
            return START_NOT_STICKY
        }
        try {
            // 表示中のActivityからのみ開始し、直ちにフォアグラウンドへ昇格。
            startForeground(MonitorNotifications.SERVICE_ID, notifications.ongoing(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            if (!hasUsageAccess(this) || !notifications.canWarn()) {
                finishMonitoring("使用状況アクセスと警告通知の許可が必要です")
                return START_NOT_STICKY
            }
            if (job?.isActive == true) return START_NOT_STICKY
            notifications.clearWarning()
            warnings = 0
            reset()
            val exceptions = AppPolicy.exceptions(this)
            val reader = UsageEventReader(getSystemService(UsageStatsManager::class.java))
            val power = getSystemService(PowerManager::class.java)
            val keyguard = getSystemService(KeyguardManager::class.java)
            studyStartingPoints = StudyRecords.summary.value.points
            studySession = StudySession(SystemClock.elapsedRealtime()).also { StudyRecords.begin(it.startElapsedMillis) }
            publish("前面アプリを検出待ち")
            job = scope.launch {
                try {
                    var lastTick = SystemClock.elapsedRealtime()
                    var lastWall = System.currentTimeMillis()
                    while (true) {
                        if (!hasUsageAccess(this@MonitoringService) || !notifications.canWarn()) {
                            finishMonitoring("権限または警告通知が無効になったため停止しました")
                            break
                        }
                        val now = SystemClock.elapsedRealtime()
                        val wall = System.currentTimeMillis()
                        if (now - lastTick > 5_000 || kotlin.math.abs((wall - lastWall) - (now - lastTick)) > 2_000) {
                            reset()
                            ignoreBefore = wall
                        }
                        lastTick = now
                        lastWall = wall
                        val events = withContext(Dispatchers.IO) { reader.read(wall) }
                        if (!power.isInteractive || keyguard.isKeyguardLocked) {
                            reset()
                            ignoreBefore = wall
                            publish("画面OFF／ロック中：計測リセット")
                        } else {
                            for (event in events) {
                                if (event.time < ignoreBefore) continue
                                val at = (now - (wall - event.time)).coerceIn(0, now)
                                advance(at, exceptions)
                                when (event.type) {
                                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                                        foreground = event.packageName
                                        activity = event.activity
                                        foregroundMissingSince = null
                                        if (event.packageName != null && event.packageName !in exceptions) lastExternalPackage = event.packageName
                                        advance(at, exceptions)
                                    }
                                    UsageEvents.Event.ACTIVITY_PAUSED -> {
                                        if (foreground == event.packageName && activity == event.activity) {
                                            foreground = null
                                            foregroundMissingSince = at
                                        }
                                    }
                                    else -> reset()
                                }
                            }
                            if (foregroundMissingSince?.let { now - it >= 1_500 } == true) reset()
                            advance(now, exceptions)
                            if (foreground != null && session.warningActive) {
                                if (!warningOutputActive) {
                                    warningOutputActive = true
                                    notifications.warn(checkNotNull(foreground))
                                    notifications.startWarningSound()
                                    warnings++
                                    warningLink = RobotConnection.startWarning()
                                }
                                warningLink?.confirm()
                            }
                            publish(when {
                                foreground == null -> "前面アプリを検出待ち"
                                warningOutputActive -> "継続警告中"
                                AppPolicy.isAllowed(foreground!!, exceptions) -> "許可アプリ／監視対象外"
                                else -> "非許可アプリを計測中"
                            })
                        }
                        val checkedAt = SystemClock.elapsedRealtime()
                        studySession?.let {
                            if (checkedAt - it.lastElapsedMillis >= 5_000) {
                                StudyRecords.checkpoint(it, checkedAt)
                            }
                        }
                        delay(500)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    finishMonitoring("監視エラーにより停止しました：${error.javaClass.simpleName}")
                }
            }
        } catch (error: RuntimeException) {
            finishMonitoring("監視を開始できません：${error.javaClass.simpleName}")
        }
        return START_NOT_STICKY
    }

    private fun advance(time: Long, exceptions: Set<String>) {
        val app = foreground ?: return
        val prohibited = !AppPolicy.isAllowed(app, exceptions)
        session.observe(prohibited, time)
        if (!prohibited) stopWarning()
    }

    private fun reset() {
        stopWarning()
        session.reset()
        foreground = null
        activity = null
        foregroundMissingSince = null
    }

    private fun stopWarning() {
        if (!warningOutputActive) return
        warningOutputActive = false
        warningLink?.stop()
        warningLink = null
        notifications.stopWarningSound()
        notifications.clearWarning()
    }

    private fun publish(message: String) {
        MonitorStatus.mutable.value = MonitorState(true, message, foreground, session.elapsedMillis / 1000,
            warnings, lastExternalPackage, studySession?.startElapsedMillis)
    }

    private fun finishMonitoring(message: String, showResult: Boolean = false) {
        job?.cancel()
        reset()
        finishStudySession(showResult)
        stopMessage = message
        MonitorStatus.mutable.value = MonitorStatus.state.value.copy(running = false, message = message,
            elapsedSeconds = 0, studyStartedElapsedMillis = null)
        stopSelf()
    }

    override fun onDestroy() {
        reset()
        finishStudySession()
        scope.cancel()
        if (receiverRegistered) unregisterReceiver(screenReceiver)
        stopForeground(STOP_FOREGROUND_REMOVE)
        MonitorStatus.mutable.value = MonitorStatus.state.value.copy(
            running = false, message = stopMessage, foregroundPackage = null, elapsedSeconds = 0,
            studyStartedElapsedMillis = null)
        super.onDestroy()
    }

    private fun finishStudySession(showResult: Boolean = false) {
        val finished = studySession ?: return
        studySession = null
        StudyRecords.finish(finished, SystemClock.elapsedRealtime(), studyStartingPoints.takeIf { showResult })
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.focusguardv2.START"
        const val ACTION_STOP = "com.example.focusguardv2.STOP"
    }
}
