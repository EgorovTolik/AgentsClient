package soft.eac.agentsclient.ui.chat.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole

/**
 * Тесты группировки строк чата (зеркало ChatRows.tsx).
 */
class ChatRowsTest {

    private var ts = 0L
    private fun msg(
        role: ChatRole,
        text: String = "",
        thinking: String? = null,
        agentId: String? = null,
        msgId: Int? = null,
        streaming: Boolean? = null,
    ) = ChatMessage(
        role = role,
        text = text,
        thinking = thinking,
        agentId = agentId,
        msgId = msgId,
        ts = ++ts,
        streaming = streaming,
    )

    private fun assistantThinkingOnly(agent: String, thinking: String) =
        msg(ChatRole.ASSISTANT, text = "", thinking = thinking, agentId = agent)

    @Test
    fun `подряд идущие thinking-only одного агента сливаются в одну группу`() {
        val rows = buildChatRows(
            listOf(
                assistantThinkingOnly("a1", "думаю 1"),
                assistantThinkingOnly("a1", "думаю 2"),
                assistantThinkingOnly("a1", "думаю 3"),
            )
        )
        assertEquals(1, rows.size)
        val g = rows[0] as ChatRow.ThinkingGroup
        assertEquals("a1", g.agentId)
        assertEquals(listOf("думаю 1", "думаю 2", "думаю 3"), g.entries.map { it.thinkingText })
    }

    @Test
    fun `обычный assistant с text разрывает группу`() {
        val rows = buildChatRows(
            listOf(
                assistantThinkingOnly("a1", "t1"),
                msg(ChatRole.ASSISTANT, text = "ответ", agentId = "a1"),
                assistantThinkingOnly("a1", "t2"),
            )
        )
        assertEquals(3, rows.size)
        assertTrue(rows[0] is ChatRow.ThinkingGroup)
        assertTrue(rows[1] is ChatRow.AssistantRow)
        assertTrue(rows[2] is ChatRow.ThinkingGroup)
        assertEquals(listOf("t2"), (rows[2] as ChatRow.ThinkingGroup).entries.map { it.thinkingText })
    }

    @Test
    fun `зомби внутри группы не ломают её и не рендерятся`() {
        val rows = buildChatRows(
            listOf(
                assistantThinkingOnly("a1", "t1"),
                msg(ChatRole.ASSISTANT, text = "", thinking = null, agentId = "a1"), // зомби
                assistantThinkingOnly("a1", "t2"),
            )
        )
        assertEquals(1, rows.size)
        val g = rows[0] as ChatRow.ThinkingGroup
        assertEquals(listOf("t1", "t2"), g.entries.map { it.thinkingText })
    }

    @Test
    fun `зомби-цепочка перед группой пропускается, группа стартует с второго сегмента`() {
        val rows = buildChatRows(
            listOf(
                msg(ChatRole.ASSISTANT, text = "", thinking = null, agentId = "a1"),
                msg(ChatRole.ASSISTANT, text = "", thinking = null, agentId = "a1"),
                assistantThinkingOnly("a1", "t1"),
            )
        )
        assertEquals(1, rows.size)
        assertTrue(rows[0] is ChatRow.ThinkingGroup)
    }

    @Test
    fun `одиночная зомби-цепочка не рендерится`() {
        val rows = buildChatRows(
            listOf(
                userMsg("привет"),
                msg(ChatRole.ASSISTANT, text = "", thinking = null, agentId = "a1"),
                msg(ChatRole.ASSISTANT, text = "", thinking = null, agentId = "a2"),
                userMsg("следующее"),
            )
        )
        assertEquals(2, rows.size)
        assertTrue(rows[0] is ChatRow.UserRow)
        assertTrue(rows[1] is ChatRow.UserRow)
    }

    @Test
    fun `разные агенты не сливаются в одну группу`() {
        val rows = buildChatRows(
            listOf(
                assistantThinkingOnly("a1", "t1"),
                assistantThinkingOnly("a2", "t2"),
            )
        )
        assertEquals(2, rows.size)
        assertEquals("a1", (rows[0] as ChatRow.ThinkingGroup).agentId)
        assertEquals("a2", (rows[1] as ChatRow.ThinkingGroup).agentId)
    }

    @Test
    fun `system-сообщение разбирается в пилюлю с parsed`() {
        val rows = buildChatRows(
            listOf(msg(ChatRole.SYSTEM, text = "Передача: orchestrator → code-worker — проверка"))
        )
        assertEquals(1, rows.size)
        val pill = rows[0] as ChatRow.SystemPill
        assertNotNull(pill.parsed)
        assertTrue(pill.parsed is ParsedSystemMessage.Handoff)
        assertEquals("orchestrator", (pill.parsed as ParsedSystemMessage.Handoff).from)
    }

    @Test
    fun `нераспознанное system-сообщение даёт null parsed и сырой текст`() {
        val rows = buildChatRows(listOf(msg(ChatRole.SYSTEM, text = "просто текст без шаблона")))
        val pill = rows[0] as ChatRow.SystemPill
        assertNull(pill.parsed)
        assertEquals("просто текст без шаблона", pill.text)
    }

    @Test
    fun `порядок и полнота — каждое не-зомби сообщение учтено ровно один раз`() {
        val messages = listOf(
            userMsg("u1"),
            assistantThinkingOnly("a1", "t1"),
            assistantThinkingOnly("a1", "t2"),
            msg(ChatRole.ASSISTANT, text = "ответ", thinking = "ещё мысли", agentId = "a1"),
            msg(ChatRole.SYSTEM, text = "Передача: a → b — r"),
            userMsg("u2"),
        )
        val rows = buildChatRows(messages)
        // user x2 + group(2 entries) + assistant + system = 5 строк
        assertEquals(5, rows.size)
        assertTrue(rows[0] is ChatRow.UserRow && (rows[0] as ChatRow.UserRow).msg.text == "u1")
        assertTrue(rows[1] is ChatRow.ThinkingGroup)
        assertEquals(2, (rows[1] as ChatRow.ThinkingGroup).entries.size)
        assertTrue(rows[2] is ChatRow.AssistantRow)
        assertTrue(rows[3] is ChatRow.SystemPill)
        assertTrue(rows[4] is ChatRow.UserRow && (rows[4] as ChatRow.UserRow).msg.text == "u2")
        // Все не-зомби сообщения учтены: 2 user + 2 thinking + 1 assistant + 1 system = 6
        val accounted = rows.count { it is ChatRow.UserRow || it is ChatRow.AssistantRow || it is ChatRow.SystemPill } +
            rows.filterIsInstance<ChatRow.ThinkingGroup>().sumOf { it.entries.size }
        assertEquals(messages.size, accounted)
    }

    @Test
    fun `streaming флаг пробрасывается в записи группы`() {
        val rows = buildChatRows(
            listOf(assistantThinkingOnly("a1", "t1").copy(streaming = true))
        )
        val g = rows[0] as ChatRow.ThinkingGroup
        assertTrue(g.entries[0].streaming)
        assertNull(g.entries[0].msgId)
    }

    @Test
    fun `msgIndex указывает на индекс исходного сообщения в raw-списке`() {
        val messages = listOf(
            userMsg("u1"),                     // idx 0
            assistantThinkingOnly("a1", "t1"), // idx 1
            assistantThinkingOnly("a1", "t2"), // idx 2
            msg(ChatRole.ASSISTANT, text = "ответ", agentId = "a1"), // idx 3
            msg(ChatRole.SYSTEM, text = "просто текст без шаблона"),  // idx 4
        )
        val rows = buildChatRows(messages)
        assertEquals(0, (rows[0] as ChatRow.UserRow).msgIndex)
        assertEquals(1, (rows[1] as ChatRow.ThinkingGroup).msgIndex)
        assertEquals(3, (rows[2] as ChatRow.AssistantRow).msgIndex)
        assertEquals(4, (rows[3] as ChatRow.SystemPill).msgIndex)
    }

    @Test
    fun `group после зомби-цепочки получает индекс первого thinking-сообщения`() {
        val messages = listOf(
            msg(ChatRole.ASSISTANT, text = "", thinking = null, agentId = "a1"), // зомби, idx 0
            assistantThinkingOnly("a1", "t1"), // idx 1
        )
        val rows = buildChatRows(messages)
        assertEquals(1, (rows[0] as ChatRow.ThinkingGroup).msgIndex)
    }

    private fun userMsg(text: String) = msg(ChatRole.USER, text = text)

    @Test
    fun `ts пробрасывается в записи группы`() {
        val messages = listOf(
            msg(ChatRole.ASSISTANT, text = "", thinking = "t1", agentId = "a1"),
            msg(ChatRole.ASSISTANT, text = "", thinking = "t2", agentId = "a1"),
        )
        val rows = buildChatRows(messages)
        val g = rows[0] as ChatRow.ThinkingGroup
        assertEquals(listOf(messages[0].ts, messages[1].ts), g.entries.map { it.ts })
    }
}
