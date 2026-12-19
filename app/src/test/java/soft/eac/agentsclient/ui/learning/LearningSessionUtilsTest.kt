package soft.eac.agentsclient.ui.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import soft.eac.agentsclient.data.model.TrainingSessionDto
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Тесты чистых утилит списка обучения (WP-6.1): группировка по дням создания, дефолтное
 * имя сессии, авто-выбор сессии для открытия. Часы/зона инжектируются параметрами —
 * без System.currentTimeMillis (детерминированно).
 */
class LearningSessionUtilsTest {

    private val zone: ZoneId = ZoneId.of("Europe/Moscow")

    /** «Сейчас» — 2026-06-10 12:00 MSK. */
    private val now: Long = ts(0, hour = 12)

    private fun ts(dayOffset: Long, hour: Int = 9, minute: Int = 30): Long =
        LocalDateTime.of(2026, 6, 10, 0, 0)
            .plusDays(dayOffset)
            .plusHours(hour.toLong())
            .plusMinutes(minute.toLong())
            .atZone(zone).toInstant().toEpochMilli()

    private fun session(id: String, createdAt: Long, name: String = "Сессия $id", completed: Boolean = false) =
        TrainingSessionDto(id = id, name = name, createdAt = createdAt, agentId = "a1", completed = completed)

    // ---------- groupSessionsByDay ----------

    @Test
    fun `группировка подряд идущими днями с заголовками Сегодня-Вчера-дата`() {
        val groups = groupSessionsByDay(
            listOf(
                session("s1", ts(0)),
                session("s2", ts(0)),
                session("s3", ts(-1)),
                session("s4", ts(-2)),
            ),
            now = now, zone = zone,
        )
        assertEquals(listOf("Сегодня", "Вчера", "08.06.2026"), groups.map { it.dayLabel })
        assertEquals(listOf("s1", "s2"), groups[0].sessions.map { it.id })
        assertEquals(listOf("s3"), groups[1].sessions.map { it.id })
        assertEquals(listOf("s4"), groups[2].sessions.map { it.id })
    }

    @Test
    fun `перерыв в днях не объединяет группы с одинаковой меткой некорректно — блоки подряд`() {
        // Подряд идущие записи одного дня — одна группа; смена дня — новый блок (зеркало lastDay).
        val groups = groupSessionsByDay(
            listOf(session("s1", ts(-3)), session("s2", ts(-3)), session("s3", ts(-2))),
            now = now, zone = zone,
        )
        assertEquals(2, groups.size)
        assertEquals(listOf("s1", "s2"), groups[0].sessions.map { it.id })
        assertTrue(groups.all { it.dayLabel.isNotBlank() })
    }

    @Test
    fun `пустой список — пустые группы`() {
        assertEquals(emptyList<SessionDayGroup>(), groupSessionsByDay(emptyList(), now = now, zone = zone))
    }

    // ---------- defaultSessionName ----------

    @Test
    fun `дефолтное имя — непустое name без изменений`() {
        val s = session("s1", ts(0), name = "Обучение Tutor")
        assertEquals("Обучение Tutor", defaultSessionName(s, zone))
    }

    @Test
    fun `дефолтное имя — пустое или пробельное name даёт Сессия dd-MM-yy HH-mm`() {
        val createdAt = LocalDateTime.of(2026, 6, 5, 8, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals("Сессия 05.06.26 08:05", defaultSessionName(session("s1", createdAt, name = ""), zone))
        assertEquals("Сессия 05.06.26 08:05", defaultSessionName(session("s1", createdAt, name = "   "), zone))
    }

    // ---------- chooseAutoOpenSession ----------

    @Test
    fun `авто-выбор — первая незавершённая сессия`() {
        val sessions = listOf(
            session("s1", ts(-2), completed = true),
            session("s2", ts(-1)),
            session("s3", ts(0)),
        )
        // Первая открытая в исходном порядке (сервер шлёт свежие сверху), а не самая свежая.
        assertEquals("s2", chooseAutoOpenSession(sessions)?.id)
    }

    @Test
    fun `авто-выбор — все завершены thì берётся свежайшая по createdAt`() {
        val sessions = listOf(
            session("s1", ts(-2), completed = true),
            session("s2", ts(0), completed = true),
            session("s3", ts(-1), completed = true),
        )
        assertEquals("s2", chooseAutoOpenSession(sessions)?.id)
    }

    @Test
    fun `авто-выбор — пустой список даёт null`() {
        assertNull(chooseAutoOpenSession(emptyList()))
    }
}
