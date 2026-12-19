package soft.eac.agentsclient.ui.chat.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.ui.chat.formatDayLabel
import java.time.Instant
import java.time.ZoneId

/**
 * Тесты date-separator'ов ленты чата (R2 §C.2-4): чип на смене календарного дня
 * + формат метки дня formatDayLabel («Сегодня»/«Вчера»/короткая дата).
 */
class ChatListItemsTest {

    private val zone = ZoneId.of("UTC")

    // «Сейчас»: 2026-12-15T12:00:00Z
    private val now = Instant.parse("2026-12-15T12:00:00Z").toEpochMilli()

    private fun ts(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private var counter = 0

    private fun userRow(iso: String): ChatRow.UserRow {
        val m = ChatMessage(role = ChatRole.USER, text = "t", ts = ts(iso))
        return ChatRow.UserRow(m, counter++)
    }

    @Test
    fun `formatDayLabel сегодня и вчера`() {
        assertEquals("Сегодня", formatDayLabel(ts("2026-12-15T08:00:00Z"), now, zone))
        assertEquals("Вчера", formatDayLabel(ts("2026-12-14T23:59:00Z"), now, zone))
    }

    @Test
    fun `formatDayLabel старый день короткая дата с месяцем`() {
        val label = formatDayLabel(ts("2026-12-10T10:00:00Z"), now, zone)
        // Короткий день + имя месяца (ru, сокращение «дек» с точкой по CLDR); без года.
        // Точность суффикса зависит от CLDR-данных JDK — проверяем день и начало месяца.
        assertTrue(label.startsWith("10"))
        assertTrue(label.startsWith("10 \u0434\u0435\u043a"))
    }

    @Test
    fun `один день — один чип перед первой строкой`() {
        val rows = listOf(
            userRow("2026-12-15T09:00:00Z"),
            userRow("2026-12-15T10:00:00Z"),
            userRow("2026-12-15T11:00:00Z"),
        )
        val items = buildChatListItems(rows, timestampOf = { (it as ChatRow.UserRow).msg.ts }, now = now, zone = zone)
        assertEquals(listOf(ChatListItem.DateChip("Сегодня")), items.filterIsInstance<ChatListItem.DateChip>())
        assertEquals(3, items.count { it is ChatListItem.RowItem })
        // Чип — первым элементом списка.
        assertEquals(ChatListItem.DateChip("Сегодня"), items.first())
    }

    @Test
    fun `смена дня вставляет чип с корректной меткой`() {
        val r1 = userRow("2026-12-13T20:00:00Z")
        val r2 = userRow("2026-12-13T22:00:00Z")
        val r3 = userRow("2026-12-14T09:00:00Z")
        val r4 = userRow("2026-12-15T08:00:00Z")
        val rows = listOf(r1, r2, r3, r4)
        val items = buildChatListItems(rows, timestampOf = { (it as ChatRow.UserRow).msg.ts }, now = now, zone = zone)
        val chips = items.filterIsInstance<ChatListItem.DateChip>()
        assertEquals(3, chips.size)
        // День r3 (14 дек) — «Вчера», день r4 (15 дек) — «Сегодня».
        assertEquals("Вчера", chips[1].label)
        assertEquals("Сегодня", chips[2].label)
        // Метка старого дня (13 дек) — короткий формат месяца (зависит от CLDR JDK).
        assertTrue(chips[0].label.startsWith("13"))
        // Порядок: чип(день 13) → r1 → r2 → чип(13 дек) → r3 → чип(Вчера) → r4.
        val kinds = items.map { if (it is ChatListItem.RowItem) "row" else "chip" }
        assertEquals(listOf("chip", "row", "row", "chip", "row", "chip", "row"), kinds)
    }

    @Test
    fun `пустой список — пустой результат`() {
        val items = buildChatListItems(emptyList(), timestampOf = { 0L }, now = now, zone = zone)
        assertEquals(emptyList<ChatListItem>(), items)
    }
}
