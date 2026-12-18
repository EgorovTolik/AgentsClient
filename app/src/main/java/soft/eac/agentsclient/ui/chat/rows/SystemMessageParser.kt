package soft.eac.agentsclient.ui.chat.rows

/**
 * Парсинг русских системных сообщений для визуального отображения.
 *
 * Зеркало `../multiagents/web/src/utils/systemMessageParser.ts` (WP-G/L2):
 * хрупкий контракт форматирования серверных system-сообщений — «Передача: … → … — …»,
 * «❓ … задал вопрос пользователю: «…»». Протокол не меняем; регулярки здесь
 * вынесены в одном месте, чтобы при смене формата правка была минимальной.
 *
 * Отличие от веба: веб резолвит agentId→имя через `agentName(id)` и возвращает
 * строковый typePart/contentPart; здесь — типизированные данные без резолва имён
 * (UI-слой сам подставит имя агента). Веб не имеет варианта handoff без reason —
 * добавлен второй шаблон (см. Handoff.reason == null).
 */

/** Типизированное разобранное системное сообщение. */
sealed interface ParsedSystemMessage {
    /** Передача управления: «Передача: <from> → <to> — <reason>». */
    data class Handoff(val from: String, val to: String, val reason: String?) : ParsedSystemMessage

    /** Вопрос от агента: «❓ <agent> задал вопрос пользователю: «<question>»». */
    data class Question(val agent: String, val question: String) : ParsedSystemMessage

    /** Не распознано — рендерить raw text как есть. */
    data object Other : ParsedSystemMessage
}

private val HANDOFF_RE = Regex("^Передача:\\s+(.+?)\\s+→\\s+(.+?)\\s+—\\s+(.*)$")
private val HANDOFF_NO_REASON_RE = Regex("^Передача:\\s+(.+?)\\s+→\\s+(.+?)\\s*$")
private val QUESTION_AGENT_RE = Regex("^❓\\s+(.+?)\\s+задал")

/**
 * Разобрать текст системного сообщения.
 *
 * @param text сырой текст system-сообщения (может быть пустым/многострочным)
 * @return [ParsedSystemMessage.Handoff] | [ParsedSystemMessage.Question] | [ParsedSystemMessage.Other]
 */
fun parseSystemMessage(text: String): ParsedSystemMessage {
    if (text.isBlank()) return ParsedSystemMessage.Other

    // «Передача: <from> → <to> — <reason>» (вариант с reason — точный шаблон веба)
    HANDOFF_RE.matchEntire(text)?.let { m ->
        val from = m.groupValues[1].trim()
        val to = m.groupValues[2].trim()
        val reason = m.groupValues[3].trim().ifEmpty { null }
        return ParsedSystemMessage.Handoff(from, to, reason)
    }
    // Вариант без reason (расширение сверх веб-шаблона; веб не содержит такого случая)
    HANDOFF_NO_REASON_RE.matchEntire(text)?.let { m ->
        return ParsedSystemMessage.Handoff(m.groupValues[1].trim(), m.groupValues[2].trim(), null)
    }

    // Вопросы от агентов — ищем последнюю закрывающую кавычку (зеркало веба)
    val questionStartIdx = text.indexOf("задал вопрос пользователю:")
    if (questionStartIdx != -1) {
        val agentMatch = QUESTION_AGENT_RE.find(text)
        if (agentMatch != null) {
            var contentPart = text
                .substring(questionStartIdx + "задал вопрос пользователю:".length)
                .trim()
            // Извлекаем контент между первой « и последней »
            val quoteStart = text.indexOf("«", questionStartIdx)
            val quoteEnd = text.lastIndexOf("»")
            if (quoteStart != -1 && quoteEnd != -1 && quoteEnd > quoteStart) {
                contentPart = text.substring(quoteStart + 1, quoteEnd)
            }
            return ParsedSystemMessage.Question(agentMatch.groupValues[1].trim(), contentPart)
        }
    }

    return ParsedSystemMessage.Other
}
