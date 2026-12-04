package com.example.focusguardv2

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.activity.SystemBarStyle
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.example.focusguardv2.monitoring.*
import com.example.focusguardv2.ui.FocusGuardHome
import com.example.focusguardv2.ui.FocusNavigation
import com.example.focusguardv2.ui.RobotIndicator
import com.example.focusguardv2.ui.FocusSettingsScreen
import com.example.focusguardv2.ui.FocusTab
import com.example.focusguardv2.ui.RobotSettingsDialog
import com.example.focusguardv2.ui.StudyChatScreen
import com.example.focusguardv2.ui.StudyChatViewModel
import com.example.focusguardv2.ui.StudyRecordsScreen
import com.example.focusguardv2.ui.StudyResultDialog
import com.example.focusguardv2.network.RobotConnection
import com.example.focusguardv2.study.StudyRecords
import com.example.focusguardv2.ui.theme.FocusGuardV2Theme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var usageGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(false)
    private var candidates by mutableStateOf(emptyList<String>())
    private var uiMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(0, 0),
            navigationBarStyle = SystemBarStyle.light(0, 0),
        )
        refreshPermissions()
        RobotConnection.initialize(this)
        StudyRecords.initialize(this)
        val chat = ViewModelProvider(this)[StudyChatViewModel::class.java]
        setContent {
            val state by MonitorStatus.state.collectAsState()
            val connection by RobotConnection.state.collectAsState()
            var showConnectionSettings by remember { mutableStateOf(false) }
            var tab by rememberSaveable { mutableStateOf(FocusTab.HOME) }
            val tabState = rememberSaveableStateHolder()
            val summary by StudyRecords.summary.collectAsState()
            val result by StudyRecords.latestResult.collectAsState()
            LaunchedEffect(tab) {
                if (tab == FocusTab.HOME || tab == FocusTab.RECORDS) {
                    while (true) {
                        StudyRecords.refresh()
                        delay(30_000)
                    }
                }
            }
            val localPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                if (it) RobotConnection.test()
                else uiMessage = "通信にはローカルネットワーク権限が必要です。監視は継続できます。"
            }
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                refreshPermissions()
                if (!it) uiMessage = "通知が未許可です。端末の通知設定から許可してください。"
            }
            FocusGuardV2Theme {
                BackHandler(enabled = tab != FocusTab.HOME) { tab = FocusTab.HOME }
                FocusNavigation(tab, onTab = { tab = it }, homeAction = {
                    RobotIndicator(connection) {
                        tab = FocusTab.SETTINGS
                        showConnectionSettings = true
                    }
                }) {
                    tabState.SaveableStateProvider(tab.name) {
                        when (tab) {
                            FocusTab.HOME -> FocusGuardHome(
                                state = state, summary = summary, ready = usageGranted && notificationsGranted,
                                message = uiMessage,
                                onStart = ::startStudy,
                                onStop = {
                                    val intent = Intent(this, MonitoringService::class.java)
                                    try {
                                        startService(intent.setAction(MonitoringService.ACTION_STOP))
                                    } catch (_: IllegalStateException) {
                                        stopService(intent)
                                    }
                                },
                                onSettings = { tab = FocusTab.SETTINGS },
                                onRecords = { tab = FocusTab.RECORDS },
                            )
                            FocusTab.RECORDS -> StudyRecordsScreen(summary, onHome = { tab = FocusTab.HOME })
                            FocusTab.AI -> StudyChatScreen(chat, onSettings = { tab = FocusTab.SETTINGS })
                            FocusTab.SETTINGS -> FocusSettingsScreen(
                                state = state, usageGranted = usageGranted, notificationsGranted = notificationsGranted, chat = chat,
                                calculatorCandidates = candidates, message = uiMessage, connection = connection,
                                weeklyGoalMinutes = summary.weeklyGoalMinutes,
                                onWeeklyGoalSave = StudyRecords::setWeeklyGoal,
                                onConnectionSettings = { showConnectionSettings = true },
                                onConnectionTest = {
                                    if (needsLocalNetworkPermission()) localPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
                                    else RobotConnection.test()
                                },
                                onUsageSettings = {
                                    openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")),
                                        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                },
                                onNotificationPermission = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                onNotificationSettings = {
                                    openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                                },
                                onBatterySettings = {
                                    openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                                },
                                onRefresh = ::refreshPermissions,
                            )
                        }
                    }
                }
                if (showConnectionSettings) RobotSettingsDialog(
                    initial = RobotConnection.settings(),
                    onDismiss = { showConnectionSettings = false },
                    onSave = RobotConnection::save,
                ) else result?.let { StudyResultDialog(it, StudyRecords::dismissResult) }
            }
        }
    }

    private fun needsLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED

    private fun startStudy() {
        refreshPermissions()
        if (!usageGranted || !notificationsGranted) {
            uiMessage = "使用状況アクセスと警告通知を許可してください。"
            return
        }
        try {
            ContextCompat.startForegroundService(this,
                Intent(this, MonitoringService::class.java).setAction(MonitoringService.ACTION_START))
            uiMessage = null
        } catch (error: RuntimeException) {
            Log.w("FocusGuard", "Could not start monitoring: ${error.javaClass.simpleName}")
            uiMessage = "学習モードを開始できませんでした。権限を確認して、もう一度お試しください。"
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        StudyRecords.refresh()
    }

    private fun refreshPermissions() {
        usageGranted = hasUsageAccess(this)
        notificationsGranted = MonitorNotifications(this).canWarn()
        candidates = AppPolicy.calculatorCandidates(this)
    }

    private fun openSettings(intent: Intent, fallback: Intent? = null) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (fallback != null) openSettings(fallback)
            else uiMessage = "設定画面を開けません。端末の設定アプリから変更してください。"
        }
    }
}
