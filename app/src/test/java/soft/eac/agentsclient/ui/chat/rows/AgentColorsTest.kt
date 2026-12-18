package soft.eac.agentsclient.ui.chat.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты детерминированной палитры агентов (зеркало format.ts agentColor).
 */
class AgentColorsTest {

    @Test
    fun `детерминизм — один и тот же id даёт один и тот же цвет`() {
        assertEquals(agentColorHex("orchestrator"), agentColorHex("orchestrator"))
        assertEquals(agentColorHex("unknown-agent-xyz"), agentColorHex("unknown-agent-xyz"))
    }

    @Test
    fun `известные агенты имеют hex из веб-палитры`() {
        assertEquals(0xFF6366F1L, agentColorHex("orchestrator"))   // indigo-500
        assertEquals(0xFF10B981L, agentColorHex("code-worker"))    // emerald-500
        assertEquals(0xFFF97316L, agentColorHex("git-manager"))    // orange-500
    }

    @Test
    fun `разные id дают разные цвета на фикстуре`() {
        val ids = listOf("orchestrator", "code-worker", "web-researcher", "feature-planner", "agent-creator", "zzz-unknown-1", "zzz-unknown-2")
        val colors = ids.map { agentColorHex(it) }
        assertEquals(colors.size, colors.toSet().size)
    }

    @Test
    fun `null даёт фиксированный slate fallback`() {
        assertEquals(0xFF64748BL, agentColorHex(null))
    }

    @Test
    fun `цветы — packed 0xFFRRGGBB (альфа 0xFF)`() {
        listOf("orchestrator", "code-worker", "unknown-id").forEach { id ->
            val c = agentColorHex(id)
            assertTrue(c and 0xFF000000L == 0xFF000000L)
            assertNotEquals(0L, c)
        }
    }
}
