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
    val msgId: Int?,
    val streaming: Boolean,
)

/** Дескриптор строки списка сообщений. */
sealed interface ChatRow {
    data class UserRow(val msg: ChatMessage) : ChatRow
    data class AssistantRow(val msg: ChatMessage, val agentId: String?, val msgId: Int?) : ChatRow
    data class ThinkingGroup(val agentId: String?, val entries: List<ThinkingEntry>) : ChatRow

    /**
     * System-пилюля. [parsed] == null, если парсер не распознал текст — UI обязан
     * отрендерить сырой text ([text]) как есть.
     */
    data class SystemPill(val parsed: ParsedSystemMessage?, val text: String) : ChatRow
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
                rows.add(ChatRow.UserRow(m))
                i++
            }
            m.role == ChatRole.SYSTEM -> {
                val parsed = parseSystemMessage(m.text)
                rows.add(
                    ChatRow.SystemPill(
                        parsed = if (parsed is ParsedSystemMessage.Other) null else parsed,
                        text = m.text,
                    )
                )
                i++
            }
            !isThinkingOnly(m) -> {
                // user/system уже обработаны; обычный assistant (с text или с thinking+text)
                rows.add(ChatRow.AssistantRow(m, m.agentId, m.msgId))
                i++
            }
            else -> {
                // Голова группы: подряд идущие thinking-only сегменты одного агента.
                val agentId = m.agentId
                val entries = mutableListOf(
                    ThinkingEntry(m.thinking!!.trim(), m.msgId, m.streaming == true)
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
                        entries.add(ThinkingEntry(n.thinking!!.trim(), n.msgId, n.streaming == true))
                        j++
                    } else {
                        break
                    }
                }
                rows.add(ChatRow.ThinkingGroup(agentId, entries))
                i = j
            }
        }
    }
    return rows
}
