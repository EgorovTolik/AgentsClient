package soft.eac.agentsclient.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxTest {

    @Test
    fun offerUpToLimitDoesNotEvict() {
        val outbox = Outbox(max = 3)
        assertFalse(outbox.offer("m1").evictedOlder)
        assertFalse(outbox.offer("m2").evictedOlder)
        assertFalse(outbox.offer("m3").evictedOlder)
        assertEquals(3, outbox.size)
    }

    @Test
    fun overflowEvictsOldestKeepsCurrent() {
        val outbox = Outbox(max = 3)
        repeat(3) { outbox.offer("m$it") } // m0, m1, m2
        val r = outbox.offer("m3")
        assertTrue("Ожидался evictedOlder при переполнении", r.evictedOlder)
        assertFalse("Текущее сообщение не должно теряться", r.delivered)
        assertEquals(3, outbox.size)
        // Вытеснено самое старое (m0), хвост — m1, m2, m3 в исходном порядке.
        assertEquals(listOf("m1", "m2", "m3"), outbox.drain { true })
    }

    @Test
    fun deliveredAlwaysFalseOnOffer() {
        val outbox = Outbox(max = 50)
        assertFalse(outbox.offer("x").delivered)
    }

    @Test
    fun drainReturnsInOrderAndRemovesOnlySent() {
        val outbox = Outbox(max = 10)
        listOf("a", "b", "c").forEach { outbox.offer(it) }
        val sent = outbox.drain { true }
        assertEquals(listOf("a", "b", "c"), sent)
        assertEquals(0, outbox.size)
    }

    @Test
    fun drainStopsWhenSocketClosedMidwayLeavesTail() {
        val outbox = Outbox(max = 10)
        listOf("a", "b", "c", "d").forEach { outbox.offer(it) }
        // «Сокет закрылся» после двух отправок: canSend считает вызовы.
        var calls = 0
        val sent = outbox.drain { calls++; calls <= 2 } // true для a и b, false дальше
        assertEquals("Проверка canSend после остановки — ещё один вызов", 3, calls)
        assertEquals(listOf("a", "b"), sent)
        assertEquals("Хвост остаётся в очереди", listOf("c", "d"), drainAll(outbox))
        // «Реконнект»: очередь пуста, повторный flush ничего не берёт.
        assertEquals(emptyList<String>(), outbox.drain { true })
    }

    @Test
    fun drainOnEmptyReturnsEmpty() {
        val outbox = Outbox()
        assertEquals(emptyList<String>(), outbox.drain { true })
    }

    @Test
    fun clearEmptiesOutbox() {
        val outbox = Outbox(max = 5)
        repeat(5) { outbox.offer("m$it") }
        assertEquals(5, outbox.size)
        outbox.clear()
        assertEquals(0, outbox.size)
        assertEquals(emptyList<String>(), outbox.drain { true })
    }

    @Test
    fun defaultLimitIsFifty() {
        val outbox = Outbox() // значение по умолчанию — как OUTBOX_MAX в api.ts
        repeat(50) { assertFalse(outbox.offer("m$it").evictedOlder) }
        assertTrue(outbox.offer("m50").evictedOlder)
        assertEquals(50, outbox.size)
    }

    @Test
    fun pollAndPushFrontKeepOrder() {
        val outbox = Outbox(max = 5)
        listOf("a", "b", "c").forEach { outbox.offer(it) }
        assertEquals("a", outbox.poll())
        // Откат первого элемента при неудачной отправке — возвращается в голову.
        outbox.pushFront("a")
        assertEquals(listOf("a", "b", "c"), outbox.drain { true })
        assertEquals(null, Outbox().poll())
    }

    private fun drainAll(outbox: Outbox): List<String> = outbox.drain { true }
}
