package soft.eac.agentsclient.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import soft.eac.agentsclient.data.model.ContextMeta
import java.time.Instant
import java.time.ZoneId

/**
 * Тесты fmtDay/groupContextsByDay/formatBytes (Sidebar.tsx: day-заголовки + formatBytes).
 * Часы инжектятся через параметр now — без System.currentTimeMillis.
 */
class FormatDayTest {

    private val zone = ZoneId.of("UTC")

    // «Сейчас»: 2026-12-15T12:00:00Z
    private val now = Instant.parse("2026-12-15T12:00:00Z").toEpochMilli()

    private fun ts(iso: String): Long = Instant.parse(iso).toEpochMilli()

    // ---------- fmtDay ----------

    @Test
    fun `сегодня отдаёт Сегодня`() {
        assertEquals("Сегодня", fmtDay(ts("2026-12-15T00:00:01Z"), now, zone))
        assertEquals("Сегодня", fmtDay(ts("2026-12-15T23:59:59Z"), now, zone))
    }

    @Test
    fun `вчера отдаёт Вчера`() {
        assertEquals("Вчера", fmtDay(ts("2026-12-14T00:00:00Z"), now, zone))
        assertEquals("Вчера", fmtDay(ts("2026-12-14T23:59:59Z"), now, zone))
    }

    @Test
    fun `более старый день отдаёт числовую дату`() {
        assertEquals("13.12.2026", fmtDay(ts("2026-12-13T23:59:59Z"), now, zone))
        assertEquals("01.01.2020", fmtDay(ts("2020-01-01T10:00:00Z"), now, zone))
        // Будущее — тоже числовая дата.
        assertEquals("20.12.2026", fmtDay(ts("2026-12-20T10:00:00Z"), now, zone))
    }

    @Test
    fun `граница суток считается по календарному дню`() {
        // 00:00 сегодняшнего дня — «Сегодня», 23:59 вчерашнего — «Вчера».
        assertEquals("Сегодня", fmtDay(ts("2026-12-15T00:00:00Z"), now, zone))
        assertEquals("Вчера", fmtDay(ts("2026-12-14T23:59:59Z"), now, zone))
    }

    // ---------- groupContextsByDay ----------

    private fun ctx(id: String, createdAtIso: String) =
        ContextMeta(id = id, name = id, createdAt = ts(createdAtIso), activeAgentId = "a1")

    @Test
    fun `пустой список даёт пустые группы`() {
        assertEquals(emptyList<ContextDayGroup>(), groupContextsByDay(emptyList(), now, zone))
    }

    @Test
    fun `контексты одного дня в одной группе с заголовком Сегодня`() {
        val list = listOf(ctx("c1", "2026-12-15T09:00:00Z"), ctx("c2", "2026-12-15T08:00:00Z"))
        val groups = groupContextsByDay(list, now, zone)
        assertEquals(1, groups.size)
        assertEquals("Сегодня", groups[0].dayLabel)
        assertEquals(listOf("c1", "c2"), groups[0].contexts.map { it.id })
    }

    @Test
    fun `разные дни подряд дают отдельные группы в исходном порядке`() {
        // Сервер шлёт свежие сверху; порядок элементов сохраняется.
        val list = listOf(
            ctx("c1", "2026-12-15T09:00:00Z"),
            ctx("c2", "2026-12-15T07:00:00Z"),
            ctx("c3", "2026-12-14T20:00:00Z"),
            ctx("c4", "2026-12-13T10:00:00Z"),
        )
        val groups = groupContextsByDay(list, now, zone)
        assertEquals(listOf("Сегодня", "Вчера", "13.12.2026"), groups.map { it.dayLabel })
        assertEquals(listOf("c1", "c2"), groups[0].contexts.map { it.id })
        assertEquals(listOf("c3"), groups[1].contexts.map { it.id })
        assertEquals(listOf("c4"), groups[2].contexts.map { it.id })
    }

    @Test
    fun `внутри дня сохраняется порядок store (свежее сверху)`() {
        val list = listOf(
            ctx("newest", "2026-12-15T11:00:00Z"),
            ctx("older", "2026-12-15T06:00:00Z"),
        )
        val groups = groupContextsByDay(list, now, zone)
        assertEquals(listOf("newest", "older"), groups.single().contexts.map { it.id })
    }

    // ---------- formatBytes ----------

    @Test
    fun `формат байтов с автоединицей и запятой`() {
        assertEquals("", formatBytes(null))
        assertEquals("", formatBytes(-5))
        assertEquals("512 Б", formatBytes(512))
        assertEquals("1 КБ", formatBytes(1024))
        assertEquals("1,47 КБ", formatBytes(1510))
        assertEquals("1,48 КБ", formatBytes(1516))
        assertEquals("3,02 МБ", formatBytes(3_166_618))
    }
}
