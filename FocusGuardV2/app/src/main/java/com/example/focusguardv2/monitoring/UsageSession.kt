package com.example.focusguardv2.monitoring

/** Androidに依存しない連続使用判定。時刻には単調増加する経過時間を渡す。 */
class UsageSession {
    private var startedAt: Long? = null
    private var warned = false
    val warningActive: Boolean get() = warned
    var elapsedMillis: Long = 0
        private set

    fun reset() {
        startedAt = null
        warned = false
        elapsedMillis = 0
    }

    fun observe(prohibited: Boolean, time: Long): Boolean {
        if (!prohibited) {
            reset()
            return false
        }
        val start = startedAt ?: time.also { startedAt = it }
        elapsedMillis = (time - start).coerceAtLeast(0)
        if (elapsedMillis >= WARNING_MILLIS && !warned) {
            warned = true
            return true
        }
        return false
    }

    companion object { const val WARNING_MILLIS = 25_000L }
}
