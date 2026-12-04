package com.example.focusguardv2.monitoring

import org.junit.Assert.*
import org.junit.Test

class UsageSessionTest {
    @Test fun warnsAt25SecondsAndOnlyOnceUntilReset() {
        val session = UsageSession()
        assertFalse(session.observe(true, 1000))
        assertFalse(session.observe(true, 25999))
        assertTrue(session.observe(true, 26000))
        assertFalse(session.observe(true, 60000))
        assertTrue(session.warningActive)
    }

    @Test fun prohibitedAppSwitchKeepsTheOriginalStartTime() {
        val session = UsageSession()
        // Chrome -> 別の非許可アプリ。パッケージの変化ではresetしない。
        assertFalse(session.observe(true, 0))
        assertFalse(session.observe(true, 15000))
        assertTrue(session.observe(true, 25000))
    }

    @Test fun allowedAppResetsTimerAndRearmsWarning() {
        val session = UsageSession()
        session.observe(true, 0)
        assertTrue(session.observe(true, 25000))
        assertFalse(session.observe(false, 26000))
        assertFalse(session.warningActive)
        assertEquals(0L, session.elapsedMillis)
        assertFalse(session.observe(true, 27000))
        assertFalse(session.observe(true, 51999))
        assertTrue(session.observe(true, 52000))
    }

    @Test fun screenOffResetDiscardsEarlierUse() {
        val session = UsageSession()
        session.observe(true, 0)
        session.observe(true, 24000)
        session.reset()
        assertEquals(0L, session.elapsedMillis)
        assertFalse(session.observe(true, 60000))
        assertFalse(session.observe(true, 84999))
        assertTrue(session.observe(true, 85000))
    }
}
