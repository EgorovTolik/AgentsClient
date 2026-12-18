package soft.eac.agentsclient.ui.chat.rows

import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole

/**
 * Типизированная группировка сообщений чата для рендера.
 *
 * Зеркало `../multiagents/web/src/components/ChatRows.tsx` (buildChatRows):
 * подряд идущие assistant-сообщения ТОЛЬКО с thinking (без text) одного agentId
 * сливаются в один [ChatRow.ThinkingGroup]; зомби-записи (пустой text и пустой
 * thinking) пропускаются и НЕ разрывают группу; обычные user/system/assistant
 * рендерятся как отдельные строки.
 *
 * Отличие от веба (намеренное): веб возвращает дескрипторы по индексу
 * (kind:"msg"|"thinking"|"hidden"), здесь — типизированные row'ы с готовыми
 * данными (msg / entries), без hidden-строк: цепочки зомби просто не порождают строк.
 */

/** Один thinking-сегмент внутри группы. */
data class ThinkingEntry(
    val thinkingText: String,
    val ts: Long,
    val msgId: Int?,
    val streaming: Boolean,
)

/**
 * Дескриптор строки списка сообщений.
 *
 * [msgIndex] — индекс исходного сообщения в сыром списке `messages` (для truncate_history
 * fromIndex; для группы — индекс первого thinking-сообщения группы). Зомби-записи строк
 * не порождают, поэтому каждый row указывает на существующее не-зомби сообщение.
 */
sealed interface ChatRow {
    /** Индекс исходного сообщения в raw-списке (для truncate_history fromIndex). */
    val msgIndex: Int

    data class UserRow(val msg: ChatMessage, override val msgIndex: Int) : ChatRow
    data class AssistantRow(val msg: ChatMessage, val agentId: String?, val msgId: Int?, override val msgIndex: Int) : ChatRow
    data class ThinkingGroup(val agentId: String?, val entries: List<ThinkingEntry>, override val msgIndex: Int) : ChatRow

    /**
     * System-пилюля. [parsed] == null, если парсер не распознал текст — UI обязан
     * отрендерить сырой text ([text]) как есть.
     */
    data class SystemPill(val parsed: ParsedSystemMessage?, val text: String, override val msgIndex: Int) : ChatRow
}

private fun isEmptyAssistant(m: ChatMessage): Boolean =
    m.role == ChatRole.ASSISTANT && m.text.isBlank() && m.thinking.isNullOrBlank()

private fun isThinkingOnly(m: ChatMessage): Boolean =
    m.role == ChatRole.ASSISTANT && m.text.isBlank() && !m.thinking.isNullOrBlank()

/**
 * Разложить список сообщений в типизированные строки со слиянием thinking-сегментов.
 * Порядок строк сохраняется; каждое не-зомби сообщение учтено ровно один раз.
 */
fun buildChatRows(messages: List<ChatMessage>): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    var i = 0
    while (i < messages.size) {
        val m = messages[i]

        // Зомби-цепочка: пропускаем и смотрим, что дальше. Если за зомби идёт
        // thinking-only сегмент — группа начинается с него (зомби не рендерятся).
        if (isEmptyAssistant(m)) {
            var j = i + 1
            while (j < messages.size && isEmptyAssistant(messages[j])) j++
            if (j < messages.size && isThinkingOnly(messages[j])) {
                i = j
                continue
            }
            // Одиночная зомби-цепочка без продолжения — не рендерится.
            i = j
            continue
        }

        when {
            m.role == ChatRole.USER -> {
                rows.add(ChatRow.UserRow(m, i))
                i++
            }
            m.role == ChatRole.SYSTEM -> {
                val parsed = parseSystemMessage(m.text)
                rows.add(
                    ChatRow.SystemPill(
                        parsed = if (parsed is ParsedSystemMessage.Other) null else parsed,
                        text = m.text,
                        msgIndex = i,
                    )
                )
                i++
            }
            !isThinkingOnly(m) -> {
                // user/system уже обработаны; обычный assistant (с text или с thinking+text)
                rows.add(ChatRow.AssistantRow(m, m.agentId, m.msgId, i))
                i++
            }
            else -> {
                // Голова группы: подряд идущие thinking-only сегменты одного агента.
                val agentId = m.agentId
                val entries = mutableListOf(
                    ThinkingEntry(m.thinking!!.trim(), m.ts, m.msgId, m.streaming == true)
                )
                var j = i + 1
                while (j < messages.size) {
                    val n = messages[j]
                    // Зомби внутри скана группы пропускаем, а не break'аем.
                    if (isEmptyAssistant(n)) {
                        j++
                        continue
                    }
                    if (isThinkingOnly(n) && n.agentId == agentId) {
                        entries.add(ThinkingEntry(n.thinking!!.trim(), n.ts, n.msgId, n.streaming == true))
                        j++
                    } else {
                        break
                    }
                }
                rows.add(ChatRow.ThinkingGroup(agentId, entries, i))
                i = j
            }
        }
    }
    return rows
}
