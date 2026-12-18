package soft.eac.agentsclient.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectDelayTest {

    @Test
    fun exponentialSequenceFromOneSecond() {
        // Зеркало nextReconnectDelayMs из web api.ts: 1s→2s→4s→…→30s.
        val expected = listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L)
        for (attempt in 0..5) {
            assertEquals("attempt=$attempt", expected[attempt], nextReconnectDelayMs(attempt))
        }
    }

    @Test
    fun cappedAtThirtySecondsForHigherAttempts() {
        for (attempt in 5..10) {
            assertEquals("attempt=$attempt", 30_000L, nextReconnectDelayMs(attempt))
        }
    }

    @Test
    fun neverExceedsMaxEvenForHugeAttempt() {
        // Защита от переполнения shift при больших счётчиках.
        assertEquals(30_000L, nextReconnectDelayMs(64))
        assertEquals(30_000L, nextReconnectDelayMs(1000))
    }

    @Test
    fun monotonicNonDecreasing() {
        var prev = 0L
        for (attempt in 0..20) {
            val d = nextReconnectDelayMs(attempt)
            assertTrue("задержки не должны убывать на attempt=$attempt", d >= prev)
            prev = d
        }
    }
}
