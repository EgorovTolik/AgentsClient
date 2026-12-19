package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.ServerMsg

/**
 * Реализация [MessageSink]: редьюсер стрима ассистента (ядро WP-2.1, здесь — рабочая заготовка,
 * чтобы AppStateStore компилировался и тестировался).
 *
 * Точное зеркало web/src/hooks/useMessageStreamer.ts: два слоя списка —
 *  - committed — подтверждённые сообщения (история), во время стрима не меняется;
 *  - streaming — активные пузыри (message_start…assistant_end), их обычно ≤1.
 *
 * Семантика fallback-пузырей и patch-правил сохранена 1:1 из трёх исходных копий App.tsx:
 *  - delta без message_start → пузырь с text = delta;
 *  - thinking_delta без message_start → пузырь с text="" и thinking = delta;
 *  - assistant_end без пузыря → пузырь с финальными text/thinking;
 *  - assistant_end по существующему пузырю: text = msg.text || накопленный, ts обновляется;
 *  - dedupe-guard: assistant_end без пузыря, но сегмент уже лежит хвостом в committed
 *    (load_context посреди рана) → дубль-пузырь НЕ создаём (проверка хвоста O(1));
 *  - «message»-событие во время стрима сначала flush'ит пузыри в историю (порядок).
 *
 * UI-группировка (buildChatRows / thinking-группы) — НЕ здесь: чистый рендер фазы 2.
 *
 * Потокобезопасность: все мутации под @Synchronized (события приходят из WS-диспетчера);
 * StateFlow публикует объединённый снимок после каждой мутации.
 */
class MessageStreamer(
    /** Часы для ts пузыря/flush — инъекция ради детерминированных тестов. */
    private val nowMillis: () -> Long = System::currentTimeMillis
) : MessageSink {

    private var committed: List<ChatMessage> = emptyList()
    private var streaming: List<ChatMessage> = emptyList()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    /** Перенести активные пузыри стрима в подтверждённую историю (сохраняя порядок). */
    private fun flush() {
        if (streaming.isEmpty()) return
        committed = committed + streaming
        streaming = emptyList()
    }

    /** Опубликовать объединённый снимок (committed + активные пузыри). */
    private fun publish() {
        _messages.value = if (streaming.isEmpty()) committed else committed + streaming
    }

    @Synchronized
    override fun replaceMessages(list: List<ChatMessage>) {
        committed = list
        streaming = emptyList()
        publish()
    }

    @Synchronized
    override fun handleStreamEvent(msg: ServerMsg) {
        when (msg) {
            // Новое сообщение истории — сначала flush активных пузырей, чтобы порядок не сломался.
            is ServerMsg.MessageMsg -> {
                flush()
                committed = committed + msg.message
            }

            is ServerMsg.MessageStartMsg -> {
                flush()
                streaming = streaming + makeBubble(msg.agentId, msg.msgId, "")
            }

            is ServerMsg.DeltaMsg -> patch(
                Kind.DELTA, msg.agentId, msg.msgId, msg.text, null
            )

            is ServerMsg.ThinkingDeltaMsg -> patch(
                Kind.THINKING_DELTA, msg.agentId, msg.msgId, msg.text, null
            )

            is ServerMsg.AssistantEndMsg -> patch(
                Kind.ASSISTANT_END, msg.agentId, msg.msgId, msg.text, msg.thinking
            )

            // Прочие типы сюда не приходят (фильтрует AppStateStore); явный no-op.
            else -> return
        }
        publish()
    }

    private enum class Kind { DELTA, THINKING_DELTA, ASSISTANT_END }

    /**
     * Patch пузыря delta/thinking_delta/assistant_end: поиск по (agentId, msgId) С КОНЦА,
     * fallback-создание пузыря, dedupe-guard assistant_end по хвосту committed.
     */
    private fun patch(kind: Kind, agentId: String, msgId: Int, text: String, thinking: String?) {
        val list = streaming
        var idx = -1
        for (i in list.indices.reversed()) {
            val m = list[i]
            if (m.role == ChatRole.ASSISTANT && m.agentId == agentId && m.msgId == msgId) {
                idx = i
                break
            }
        }
        if (idx < 0) {
            // Fallback: событие без message_start (или после flush/reload) — создаём пузырь.
            if (kind == Kind.ASSISTANT_END && isAlreadyCommittedTail(agentId, text, thinking)) {
                // Guard от дублей при ресинке: сегмент уже в истории — дубль-пузырь не создаём.
                return
            }
            val bubble = when (kind) {
                Kind.DELTA -> makeBubble(agentId, msgId, text)
                Kind.THINKING_DELTA -> makeBubble(agentId, msgId, "", thinking = text)
                Kind.ASSISTANT_END -> makeBubble(agentId, msgId, text, thinking)
            }
            streaming = list + bubble
        } else {
            val prev = list[idx]
            val next = when (kind) {
                Kind.DELTA -> prev.copy(text = prev.text + text)
                Kind.THINKING_DELTA -> prev.copy(thinking = (prev.thinking ?: "") + text)
                // assistant_end: финальный текст приоритетнее накопленного, ts обновляем
                // (зеркало оригиналов: text = msg.text || prev.text; thinking = msg.thinking || prev.thinking).
                Kind.ASSISTANT_END -> prev.copy(
                    text = text.ifEmpty() { prev.text },
                    thinking = nonEmpty(msgThinking = thinking, prevThinking = prev.thinking),
                    ts = nowMillis()
                )
            }
            streaming = if (idx == list.size - 1) {
                list.toMutableList().also { it[idx] = next }
            } else {
                list.toMutableList().also { it[idx] = next }
            }
        }
    }

    /**
     * Dedupe-guard (зеркало useMessageStreamer.ts): assistant_end без пузыря, но пограничный
     * сегмент успел персиститься в историю до readMessages — совпадение по хвосту
     * (agentId, text строго, thinking при непустом) → уже в истории, дубль не создаём.
     */
    private fun isAlreadyCommittedTail(agentId: String, text: String, thinking: String?): Boolean {
        val last = committed.lastOrNull() ?: return false
        return last.role == ChatRole.ASSISTANT &&
            last.agentId == agentId &&
            last.text == text &&
            (thinking.isNullOrEmpty() || (last.thinking ?: "") == thinking)
    }

    private fun nonEmpty(msgThinking: String?, prevThinking: String?): String? =
        msgThinking?.ifEmpty { null } ?: prevThinking?.ifEmpty { null }

    private fun makeBubble(agentId: String, msgId: Int, text: String, thinking: String? = null) =
        ChatMessage(
            role = ChatRole.ASSISTANT,
            agentId = agentId,
            msgId = msgId,
            text = text,
            thinking = thinking,
            ts = nowMillis()
        )
}
