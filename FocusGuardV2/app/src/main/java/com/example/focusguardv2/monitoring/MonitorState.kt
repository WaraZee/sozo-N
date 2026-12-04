package com.example.focusguardv2.monitoring

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MonitorState(
    val running: Boolean = false,
    val message: String = "監視は停止しています",
    val foregroundPackage: String? = null,
    val elapsedSeconds: Long = 0,
    val warningCount: Int = 0,
    val lastExternalPackage: String? = null,
    val studyStartedElapsedMillis: Long? = null,
)

object MonitorStatus {
    internal val mutable = MutableStateFlow(MonitorState())
    val state = mutable.asStateFlow()
}

fun hasUsageAccess(context: Context): Boolean =
    context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
    ) == AppOpsManager.MODE_ALLOWED
