package com.example.focusguardv2.network

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ConnectionState(val message: String = "未設定／未接続テスト", val busy: Boolean = false)

/** 接続テストと、監視から確認された警告セッションの通信。 */
object RobotConnection {
    private lateinit var store: RobotSettingsStore
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)
    private val mutable = MutableStateFlow(ConnectionState())
    val state = mutable.asStateFlow()
    private var current = RobotSettings()
    private var version = 0L

    @Synchronized fun initialize(context: Context) {
        if (::store.isInitialized) return
        app = context.applicationContext
        store = RobotSettingsStore(app)
        current = store.load()
        mutable.value = ConnectionState(if (current.validationError() == null) "設定済み・未接続テスト" else "接続先が未設定です（ローカル警告のみ）")
    }

    @Synchronized fun settings() = current

    @Synchronized fun save(settings: RobotSettings): String? {
        settings.validationError()?.let { return it }
        store.save(settings)
        current = settings
        version++
        mutable.value = ConnectionState("設定を保存しました・未接続テスト", inFlight.get())
        return null
    }

    internal class WarningLink {
        private val validUntil = AtomicLong(0)
        internal var job: Job? = null

        fun confirm() = validUntil.set(SystemClock.elapsedRealtime() + 1_500)
        fun stop() {
            validUntil.set(0)
            job?.cancel()
        }

        fun fresh() = SystemClock.elapsedRealtime() < validUntil.get()
    }

    @Synchronized internal fun startWarning(): WarningLink? {
        val settings = current
        if (settings.validationError() != null || !localNetworkAllowed()) return null
        val requestVersion = version
        val link = WarningLink().apply { confirm() }
        val id = UUID.randomUUID().toString()
        link.job = scope.launch {
            val client = RobotHttpClient()
            var sequence = 0
            var startAttempted = false
            var linkFailed = false
            try {
                if (!link.fresh() || !settingsCurrent(requestVersion)) return@launch
                startAttempted = true
                client.warning(settings, id, "start", sequence)
                warningMessage(requestVersion, "ロボットが継続警告を受け付けました")
                while (true) {
                    delay(1_000)
                    if (!link.fresh() || !settingsCurrent(requestVersion)) break
                    client.warning(settings, id, "heartbeat", ++sequence)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: WarningRejected) {
                linkFailed = true
                val message = when (error.status) {
                    401 -> "警告の認証に失敗しました。トークンを確認してください"
                    404 -> "ロボットのサーバーを継続警告対応版へ更新してください"
                    408 -> "警告の時刻が合いません。端末とロボットの時計を確認してください"
                    503 -> "ロボットの継続警告を利用できません"
                    else -> "ロボットの継続警告を終了しました"
                }
                warningMessage(requestVersion, message)
            } catch (_: Exception) {
                linkFailed = true
                warningMessage(requestVersion, "警告通信が途絶えました。Pi側でタイムアウト停止します")
            } finally {
                if (startAttempted) withContext(NonCancellable) {
                    // 開始応答が失われても、同じIDの停止を1回だけ要求する。
                    val stopped = runCatching { client.warning(settings, id, "stop", ++sequence) }.isSuccess
                    if (!linkFailed) warningMessage(requestVersion, if (stopped) {
                        "ロボットが警告の停止要求を受け付けました"
                    } else "停止応答を確認できません。Pi側でタイムアウト停止します")
                }
            }
        }
        return link
    }

    @Synchronized private fun settingsCurrent(requestVersion: Long) = version == requestVersion

    @Synchronized private fun warningMessage(requestVersion: Long, message: String) {
        if (version == requestVersion) mutable.value = ConnectionState(message, inFlight.get())
    }

    private fun localNetworkAllowed() = Build.VERSION.SDK_INT < 37 ||
        app.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED

    @Synchronized fun test() {
        val settings = current
        if (settings.validationError() != null) {
            mutable.value = ConnectionState("接続先が未設定です（ローカル警告のみ）", inFlight.get())
            return
        }
        if (!localNetworkAllowed()) {
            mutable.value = ConnectionState("ローカルネットワーク権限が必要です", inFlight.get())
            return
        }
        if (!inFlight.compareAndSet(false, true)) return
        val requestVersion = version
        mutable.value = ConnectionState("接続テスト中…", true)
        scope.launch {
            val message = try {
                RobotHttpClient().request(settings)
            } catch (_: Exception) {
                // URL・ヘッダー・認証情報を例外メッセージやログへ出さない。
                "通信失敗／応答不明：監視は継続します（再送しません）"
            }
            synchronized(this@RobotConnection) {
                inFlight.set(false)
                if (version == requestVersion) mutable.value = ConnectionState(message)
                else mutable.value = ConnectionState("設定変更済み・再度接続テストしてください")
            }
        }
    }
}
