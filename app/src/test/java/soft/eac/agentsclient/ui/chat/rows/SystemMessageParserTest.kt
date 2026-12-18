package soft.eac.agentsclient.ui.chat.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты парсера русских системных сообщений (зеркало systemMessageParser.ts).
 */
class SystemMessageParserTest {

    @Test
    fun `handoff с reason`() {
        val parsed = parseSystemMessage("Передача: orchestrator → code-worker — проверить код")
        assertTrue(parsed is ParsedSystemMessage.Handoff)
        parsed as ParsedSystemMessage.Handoff
        assertEquals("orchestrator", parsed.from)
        assertEquals("code-worker", parsed.to)
        assertEquals("проверить код", parsed.reason)
    }

    @Test
    fun `handoff без reason`() {
        val parsed = parseSystemMessage("Передача: orchestrator → code-worker")
        assertTrue(parsed is ParsedSystemMessage.Handoff)
        parsed as ParsedSystemMessage.Handoff
        assertEquals("orchestrator", parsed.from)
        assertEquals("code-worker", parsed.to)
        assertEquals(null, parsed.reason)
    }

    @Test
    fun `question с вложенными кавычками`() {
        // Контент между первой « и последней » (зеркало веба)
        val text = "❓ code-worker задал вопрос пользователю: «Первая «вложенная» строка»"
        val parsed = parseSystemMessage(text)
        assertTrue(parsed is ParsedSystemMessage.Question)
        parsed as ParsedSystemMessage.Question
        assertEquals("code-worker", parsed.agent)
        assertEquals("Первая «вложенная» строка", parsed.question)
    }

    @Test
    fun `question без кавычек — сырой контент после маркера`() {
        val parsed = parseSystemMessage("❓ a1 задал вопрос пользователю: как дела?")
        assertTrue(parsed is ParsedSystemMessage.Question)
        parsed as ParsedSystemMessage.Question
        assertEquals("a1", parsed.agent)
        assertEquals("как дела?", parsed.question)
    }

    @Test
    fun `неизвестный текст — Other`() {
        assertTrue(parseSystemMessage("просто сообщение без шаблона") is ParsedSystemMessage.Other)
    }

    @Test
    fun `пустой текст — Other`() {
        assertTrue(parseSystemMessage("") is ParsedSystemMessage.Other)
        assertTrue(parseSystemMessage("   ") is ParsedSystemMessage.Other)
    }

    @Test
    fun `многострочный текст без шаблона — Other`() {
        val text = "строка 1\nстрока 2\nстрока 3"
        assertTrue(parseSystemMessage(text) is ParsedSystemMessage.Other)
    }

    @Test
    fun `многострочный вопрос с кавычками извлекается целиком`() {
        // ❓ в начале, вопрос с переносом строки внутри «»
        val text = "❓ a1 задал вопрос пользователю:\n«строка 1\nстрока 2»"
        val parsed = parseSystemMessage(text)
        assertTrue(parsed is ParsedSystemMessage.Question)
        parsed as ParsedSystemMessage.Question
        assertEquals("a1", parsed.agent)
        assertEquals("строка 1\nстрока 2", parsed.question)
    }
}
