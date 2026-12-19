package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.ServerMsg

/**
 * Тесты редьюсера стрима (WP-2.1 заготовка): полный цикл, fallback-пузыри,
 * dedupe-guard assistant_end, replaceMessages, flush по «message».
 * Логика сверена с web/src/hooks/useMessageStreamer.ts.
 */
class MessageStreamerTest {

    private var clock = 1_000L
    private fun streamer() = MessageStreamer { clock++ }

    private fun userMsg(text: String) = ChatMessage(ChatRole.USER, text = text, ts = 1)

    @Test
    fun `полный цикл стрима start-delta-end`() {
        val s = streamer()
        s.replaceMessages(listOf(userMsg("привет")))
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", msgId = 7))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 7, "He"))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 7, "llo"))
        s.handleStreamEvent(ServerMsg.AssistantEndMsg("c1", "a1", 7, "Hello!"))

        val msgs = s.messages.value
        assertEquals(2, msgs.size) // user + пузырь стрима
        assertEquals("Hello!", msgs[1].text) // финальный текст приоритетнее накопленного
        assertEquals("a1", msgs[1].agentId)
        assertEquals(7, msgs[1].msgId)
    }

    @Test
    fun `delta накапливается в пузыре`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", 1))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "аб"))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "а"))
        assertEquals("аба", s.messages.value.single().text)
    }

    @Test
    fun `thinking_delta без message_start создаёт fallback-пузырь`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.ThinkingDeltaMsg("c1", "a1", 3, "hmm "))
        s.handleStreamEvent(ServerMsg.ThinkingDeltaMsg("c1", "a1", 3, "..."))
        val bubble = s.messages.value.single()
        assertEquals("", bubble.text)
        assertEquals("hmm ...", bubble.thinking)
    }

    @Test
    fun `delta без message_start создаёт fallback-пузырь с текстом`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 5, "голый текст"))
        val bubble = s.messages.value.single()
        assertEquals("голый текст", bubble.text)
    }

    @Test
    fun `message_start флашит предыдущий пузырь в историю (контракт web)`() {
        // По контракту web message_start сбрасывает streaming-слой (flush) — параллельные
        // стримы в streaming не живут; первый пузырь уходит в committed.
        val s = streamer()
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", 1))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "A1"))
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a2", 2))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a2", 2, "B2"))
        val msgs = s.messages.value
        assertEquals(2, msgs.size)
        assertEquals("A1", msgs[0].text) // a1 ушёл в историю при flush
        assertEquals("B2", msgs[1].text)
    }

    @Test
    fun `поиск пузыря по agentId-msgId с конца — fallback-пузырь в хвосте не мешает`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", 1))
        // Fallback-пузырь для a2 (delta без message_start) — в хвосте streaming.
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a2", 2, "B2"))
        // delta для a1 — поиск идёт с конца, должен найти пузырь a1 по индексу 0.
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "A1"))
        val msgs = s.messages.value
        assertEquals(2, msgs.size)
        assertEquals("A1", msgs[0].text)
        assertEquals("B2", msgs[1].text)
    }

    @Test
    fun `assistant_end по пузырю приоритет финального текста и thinking`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", 1))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "накопленное"))
        s.handleStreamEvent(ServerMsg.ThinkingDeltaMsg("c1", "a1", 1, "думал "))
        s.handleStreamEvent(ServerMsg.AssistantEndMsg("c1", "a1", 1, "", "думал финал"))
        val bubble = s.messages.value.single()
        // text: msg.text "" || prev → накопленный; thinking: msg.thinking приоритетнее
        assertEquals("накопленное", bubble.text)
        assertEquals("думал финал", bubble.thinking)
    }

    @Test
    fun `dedupe-guard assistant_end — сегмент уже в истории хвостом`() {
        val s = streamer()
        val tail = ChatMessage(ChatRole.ASSISTANT, agentId = "a1", msgId = 9, text = "done", ts = 5)
        s.replaceMessages(listOf(userMsg("q"), tail))
        // Ресинк посреди рана: assistant_end приходит ПОСЛЕ load_context, стрим-слой пуст.
        s.handleStreamEvent(ServerMsg.AssistantEndMsg("c1", "a1", 9, "done"))
        val msgs = s.messages.value
        assertEquals(2, msgs.size) // дубль-пузырь НЕ создан
    }

    @Test
    fun `dedupe-guard не срабатывает при несовпадении текста`() {
        val s = streamer()
        val tail = ChatMessage(ChatRole.ASSISTANT, agentId = "a1", msgId = 9, text = "старый", ts = 5)
        s.replaceMessages(listOf(tail))
        s.handleStreamEvent(ServerMsg.AssistantEndMsg("c1", "a1", 9, "новый"))
        assertEquals(2, s.messages.value.size) // guard только по строгому совпадению хвоста
    }

    @Test
    fun `message во время стрима flush-ит пузыри в историю и сохраняет порядок`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", 1))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "поток"))
        val incoming = ChatMessage(ChatRole.USER, text = "следующее", ts = 2)
        s.handleStreamEvent(ServerMsg.MessageMsg("c1", incoming))
        val msgs = s.messages.value
        assertEquals(2, msgs.size)
        assertEquals("поток", msgs[0].text) // пузырь стрима первым
        assertEquals("следующее", msgs[1].text)
    }

    @Test
    fun `replaceMessages сбрасывает стрим`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.MessageStartMsg("c1", "a1", 1))
        s.handleStreamEvent(ServerMsg.DeltaMsg("c1", "a1", 1, "черновик"))
        assertTrue(s.messages.value.isNotEmpty())
        s.replaceMessages(listOf(userMsg("новая история")))
        val msgs = s.messages.value
        assertEquals(1, msgs.size)
        assertEquals("новая история", msgs[0].text)
    }

    @Test
    fun `несвои типы ServerMsg игнорируются`() {
        val s = streamer()
        s.handleStreamEvent(ServerMsg.ErrorMsg("boom"))
        s.handleStreamEvent(ServerMsg.RunEndMsg("c1", "a1"))
        assertTrue(s.messages.value.isEmpty())
    }
}
