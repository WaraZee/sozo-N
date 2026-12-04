package com.example.focusguardv2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.focusguardv2.network.RobotHttpClient
import com.example.focusguardv2.network.RobotSettings
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 手動指定した疑似サーバーだけへ接続。アプリの保存済み接続設定を変更しない。 */
@RunWith(AndroidJUnit4::class)
class RobotHttpInstrumentedTest {
    @Test fun statusAlarmAndDuplicateResponse() {
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("robotHost").orEmpty()
        val token = args.getString("robotToken").orEmpty()
        assumeTrue("疑似サーバー指定時だけ実行", host.isNotBlank() && token.isNotBlank())
        val settings = RobotSettings(host, args.getString("robotPort") ?: "8000", token)
        val client = RobotHttpClient()
        assertTrue("GET /status", client.request(settings).startsWith("接続テスト成功"))
        val id = UUID.randomUUID().toString()
        val at = System.currentTimeMillis()
        assertTrue("POST /alarm", client.request(settings, id, at).startsWith("警告送信成功"))
        assertTrue("同一IDの再送は疑似動作させない", client.request(settings, id, at).startsWith("重複警告"))
    }
}
