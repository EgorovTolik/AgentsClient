package soft.eac.agentsclient.ui.learning

import soft.eac.agentsclient.data.model.TrainingSessionDto
import soft.eac.agentsclient.ui.chat.fmtDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Чистые функции списка обучающих сессий (WP-6.1; зеркало LearningPage.tsx).
 * JVM-only — без Compose/Android, тестируются в LearningSessionUtilsTest.
 */

/** Группа обучающих сессий одного дня создания (заголовок + элементы в исходном порядке). */
data class SessionDayGroup(val dayLabel: String, val sessions: List<TrainingSessionDto>)

/**
 * Группировка сессий подряд идущими блоками по дате создания (зеркало LearningPage.tsx:
 * `lastDay`/`dayKey` — заголовок дня перед первым элементом этого дня; fmtDay из
 * ui/chat/SidebarContent.kt — «Сегодня»/«Вчера»/«dd.MM.yyyy»). Порядок внутри группы
 * сохраняется как в списке (сервер сортирует свежие сверху).
 */
fun groupSessionsByDay(
    sessions: List<TrainingSessionDto>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<SessionDayGroup> {
    if (sessions.isEmpty()) return emptyList()
    val groups = mutableListOf<MutableList<TrainingSessionDto>>()
    var lastDay: LocalDate? = null
    for (s in sessions) {
        val day = Instant.ofEpochMilli(s.createdAt).atZone(zone).toLocalDate()
        if (day != lastDay) {
            groups.add(mutableListOf())
            lastDay = day
        }
        groups.last().add(s)
    }
    return groups.map { items ->
        SessionDayGroup(dayLabel = fmtDay(items.first().createdAt, now, zone), sessions = items.toList())
    }
}

/** Имя сессии по дефолту (зеркало LearningPage.tsx: `Сессия ${toLocaleString(...)}`). */
private val SESSION_NAME_FALLBACK_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yy HH:mm")

/**
 * Отображаемое имя сессии: [TrainingSessionDto.name], если непустое; иначе дефолт
 * «Сессия dd.MM.yy HH:mm» (веб использует toLocaleString ru-RU — здесь упрощённый
 * фиксированный паттерн, семантика та же: день.месяц + время создания).
 */
fun defaultSessionName(
    session: TrainingSessionDto,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val name = session.name.trim()
    if (name.isNotEmpty()) return name
    val dt = Instant.ofEpochMilli(session.createdAt).atZone(zone)
    return "Сессия ${dt.format(SESSION_NAME_FALLBACK_FORMAT)}"
}

/**
 * Авто-выбор сессии для открытия без явного URL-таргета (приоритеты 2–3 из
 * LearningPage.tsx loadSessions): первая незавершённая; если все завершены —
 * свежайшая по createdAt (maxByOrNull возвращает ПЕРВЫЙ максимум при равенстве,
 * как стабильный sort). Пустой список → null. Приоритет 1 (target из URL) и 0
 * (явный выбор пользователя) обрабатываются навигацией/диалогами на уровне экрана.
 */
fun chooseAutoOpenSession(sessions: List<TrainingSessionDto>): TrainingSessionDto? =
    sessions.firstOrNull { !it.completed } ?: sessions.maxByOrNull { it.createdAt }
