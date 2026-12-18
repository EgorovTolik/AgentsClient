package soft.eac.agentsclient.ui.chat

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Форматирование времени сообщений чата (зеркало fmtTime/fmtClock из utils/format.ts).
 * Чистая функция без System.currentTimeMillis внутри — часы инжектятся параметром
 * для тестируемости (граница полуночи и т.п.).
 *
 * Сегодня → «HH:MM»; иначе → «DD.MM.YYYY HH:MM» (числовой формат, локаль ru).
 */
fun formatTime(
    ts: Long,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val d = Instant.ofEpochMilli(ts).atZone(zone)
    val n = Instant.ofEpochMilli(now).atZone(zone)
    if (d.toLocalDate() == n.toLocalDate()) {
        return d.format(DateTimeFormatter.ofPattern("HH:mm"))
    }
    return d.format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
}

/** Только время суток «HH:MM» (для сводки 💭-блока). */
fun formatClock(ts: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
