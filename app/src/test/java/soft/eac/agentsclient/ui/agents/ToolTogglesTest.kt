package soft.eac.agentsclient.ui.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты чистой логики переключения disabledTools (AgentEditor.tsx toggleTool / master-checkbox).
 */
class ToolTogglesTest {

    @Test
    fun `toggle добавляет тулз в denylist`() {
        assertEquals(listOf("bash", "write"), ToolToggles.toggle(listOf("bash"), "write"))
    }

    @Test
    fun `toggle убирает тулз из denylist`() {
        assertEquals(listOf("write"), ToolToggles.toggle(listOf("bash", "write"), "bash"))
    }

    @Test
    fun `toggle идемпотентен по составу — дубликат не появляется`( ) {
        // повторный toggle on→off→on возвращает исходный список
        val once = ToolToggles.toggle(emptyList(), "read")
        val twice = ToolToggles.toggle(once, "read")
        assertEquals(emptyList<String>(), twice)
    }

    @Test
    fun `мастер-чекбокс отключает всю группу когда все включены`() {
        val result = ToolToggles.toggleGroup(listOf("bash"), listOf("read", "write"), allEnabled = true)
        assertTrue(result.containsAll(listOf("bash", "read", "write")))
        assertEquals(3, result.size)
    }

    @Test
    fun `мастер-чекбокс включает всю группу когда часть выключена`() {
        val result = ToolToggles.toggleGroup(listOf("bash", "read", "mcp"), listOf("read", "write"), allEnabled = false)
        assertEquals(listOf("bash", "mcp"), result)
    }

    @Test
    fun `toggleGroup без дубликатов`() {
        val result = ToolToggles.toggleGroup(listOf("read"), listOf("read", "write"), allEnabled = true)
        assertEquals(listOf("read", "write"), result)
    }

    @Test
    fun `isEnabled и enabledCount по denylist`() {
        val disabled = listOf("a", "b")
        assertFalse(ToolToggles.isEnabled(disabled, "a"))
        assertTrue(ToolToggles.isEnabled(disabled, "c"))
        assertEquals(1, ToolToggles.enabledCount(disabled, listOf("a", "b", "c")))
    }
}
