package tv.torrframe

import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.server.ServerRecovery

class ServerRecoveryTest {
    @Test fun consecutiveFailuresHaveABoundedBackoff() {
        val recovery = ServerRecovery()
        assertEquals(listOf(1_000L, 3_000L, 8_000L, null, null), List(5) { recovery.retryDelay() })
    }

    @Test fun healthMustRecoverContinuouslyBeforeResettingAttempts() {
        val recovery = ServerRecovery()
        assertEquals(1_000L, recovery.retryDelay())
        assertTrue(recovery.health(false, 10))
        assertTrue(recovery.health(true, 20))
        assertTrue(recovery.health(false, 30))
        assertFalse(recovery.health(false, 40))
        assertEquals(3_000L, recovery.retryDelay())
        assertTrue(recovery.health(true, 50))
        assertTrue(recovery.health(true, 120_050))
        assertEquals(1_000L, recovery.retryDelay())
    }
}
