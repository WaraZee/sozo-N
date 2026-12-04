package com.example.focusguardv2.network

import org.junit.Assert.*
import org.junit.Test

class RobotSettingsTest {
    private fun settings(host: String, port: String = "8000") = RobotSettings(host, port, "x".repeat(32))

    @Test fun acceptsOnlyLocalIpv4Destinations() {
        listOf("192.168.1.10", "10.0.0.2", "172.16.0.2", "127.0.0.1").forEach {
            assertNull(settings(it).validationError())
        }
        listOf("8.8.8.8", "172.32.0.1", "192.168.1.999", "localhost", "192.168.001.2",
            "192.168.1.1/path", "192.168.1.1:8000", "").forEach {
            assertNotNull(settings(it).validationError())
        }
    }

    @Test fun validatesPortAndTokenBeforeNetworkUse() {
        listOf("0", "65536", "abc", "").forEach { assertNotNull(settings("192.168.1.2", it).validationError()) }
        assertNotNull(settings("192.168.1.2").copy(token = "").validationError())
        assertNotNull(settings("192.168.1.2").copy(token = "x".repeat(16) + "\n").validationError())
    }

    @Test fun settingsToStringDoesNotDiscloseToken() {
        val config = settings("192.168.1.2")
        assertFalse(config.toString().contains(config.token))
    }
}
