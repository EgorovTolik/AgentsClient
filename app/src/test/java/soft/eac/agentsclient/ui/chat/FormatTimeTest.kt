package soft.eac.agentsclient.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/**
 * Тесты форматирования времени чата (fmtTime/fmtClock из utils/format.ts).
 * Часы инжектятся через параметр now — без System.currentTimeMillis.
 */
class FormatTimeTest {

    private val zone = ZoneId.of("UTC")

    // «Сейчас»: 2026-12-15T10:00:00Z
    private val now = java.time.Instant.parse("2026-12-15T10:00:00Z").toEpochMilli()

    @Test
    fun `сегодня отдаёт только время`() {
        val ts = java.time.Instant.parse("2026-12-15T08:05:00Z").toEpochMilli()
        assertEquals("08:05", formatTime(ts, now, zone))
    }

    @Test
    fun `вчера отдаёт дату и время`() {
        val ts = java.time.Instant.parse("2026-12-14T23:59:00Z").toEpochMilli()
        assertEquals("14.12.2026 23:59", formatTime(ts, now, zone))
    }

    @Test
    fun `начало суток считается сегодняшним`() {
        val ts = java.time.Instant.parse("2026-12-15T00:00:01Z").toEpochMilli()
        assertEquals("00:00", formatTime(ts, now, zone))
    }

    @Test
    fun `конец вчера отдаёт дату`() {
        val ts = java.time.Instant.parse("2026-12-14T23:59:59Z").toEpochMilli()
        assertEquals("14.12.2026 23:59", formatTime(ts, now, zone))
    }

    @Test
    fun `другой год даёт полную дату`() {
        val ts = java.time.Instant.parse("2025-12-31T23:30:00Z").toEpochMilli()
        assertEquals("31.12.2025 23:30", formatTime(ts, now, zone))
    }

    @Test
    fun `formatClock отдаёт только время`() {
        val ts = java.time.Instant.parse("2026-01-05T03:04:00Z").toEpochMilli()
        assertEquals("03:04", formatClock(ts, zone))
    }
}
