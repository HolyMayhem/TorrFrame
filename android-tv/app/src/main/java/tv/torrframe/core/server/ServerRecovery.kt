package tv.torrframe.core.server

internal class ServerRecovery {
    private var attempts = 0
    private var healthySince: Long? = null
    private var failedProbes = 0

    fun health(healthy: Boolean, nowMs: Long): Boolean {
        if (healthy) {
            failedProbes = 0
            val since = healthySince ?: nowMs.also { healthySince = it }
            if (nowMs - since >= STABLE_MS) attempts = 0
        } else {
            healthySince = null
            failedProbes++
        }
        return failedProbes < 2
    }

    fun retryDelay(): Long? {
        failedProbes = 0
        healthySince = null
        return BACKOFF.getOrNull(attempts)?.also { attempts++ }
    }

    companion object {
        private val BACKOFF = longArrayOf(1_000, 3_000, 8_000)
        private const val STABLE_MS = 120_000L
    }
}
