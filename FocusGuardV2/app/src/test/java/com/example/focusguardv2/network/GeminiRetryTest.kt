package com.example.focusguardv2.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GeminiRetryTest {
    @Test fun retriesOnlyTemporaryHttpErrorsAndStopsAfterThreeRetries() = runBlocking {
        val waits = mutableListOf<Long>()
        val codes = listOf(500, 502, 503, 504)
        var requests = 0
        val ending = runCatching {
            retryGemini(pause = { waits.add(it) }) {
                throw ChatRequestException("test", codes[requests++])
            }
        }.exceptionOrNull() as ChatRequestException
        assertEquals(504, ending.httpCode)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
        for (status in listOf(400, 401, 403, 429, null)) {
            val failure = runCatching {
                retryGemini(pause = { error("Unexpected retry") }) { throw ChatRequestException("test", status) }
            }.exceptionOrNull() as ChatRequestException
            assertEquals(status, failure.httpCode)
        }
        val recovered = retryGemini(pause = {}) {
            if (requests++ == 4) throw ChatRequestException("test", 503)
            "recovered"
        }
        assertEquals("recovered", recovered)
    }

    @Test fun hidesCredentialsQuestionsAndUrlsInDisplayDetails() {
        val key = "example-test-key"
        val text = "テスト専用の質問"
        val redacted = redactGeminiError("Rejected $text ($key) at https://example.test/?key=$key",
            listOf(key, text))
        assertFalse(redacted.contains(key))
        assertFalse(redacted.contains(text))
        assertFalse(redacted.contains("https://"))
        assertEquals("Rejected [非表示] ([非表示]) at [URL非表示]", redacted)
    }
}
