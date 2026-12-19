package soft.eac.agentsclient.ui.chat.rows

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import soft.eac.agentsclient.ui.chat.formatDayLabel

/**
 * Элемент списка чата: строка сообщения ([RowItem]) или date-separator-чип дня
 * ([DateChip], R2 §C.2-4 — «Сегодня»/«Вчера»/короткая дата на смене календарного дня).
 */
sealed interface ChatListItem {
    data class RowItem(val row: ChatRow) : ChatListItem
    data class DateChip(val label: String) : ChatListItem
}

/**
 * Вставить date-chip'и между [ChatRow]: перед первой строкой каждого нового
 * календарного дня (включая самую первую строку — чип «Сегодня»/«Вчера»/дата).
 *
 * Чистая функция: время суток берётся из [timestampOf] (в ChatScreen резолвится
 * через messages[msgIndex].ts), «сейчас» инжектится через [now] для тестов.
 */
fun buildChatListItems(
    rows: List<ChatRow>,
    timestampOf: (ChatRow) -> Long,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<ChatListItem> {
    val items = mutableListOf<ChatListItem>()
    var prevDay: LocalDate? = null
    for (row in rows) {
        val ts = timestampOf(row)
        val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        if (day != prevDay) {
            items.add(ChatListItem.DateChip(formatDayLabel(ts, now, zone)))
            prevDay = day
        }
        items.add(ChatListItem.RowItem(row))
    }
    return items
}
