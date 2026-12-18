package soft.eac.agentsclient.ui.skills

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Выбор навыков в чате (WP-4.2; зеркало состояния списка [Selected] в web SkillPicker.tsx).
 * Чистый JVM-слой без Compose-зависимостей: переключение/снятие/сброс выбранных id.
 * Хранит только выбор (Set<String>) — уже применённые навыки (store.appliedSkills) не входят
 * в выбор и отмечаются отдельно в пикере как «(применён)».
 *
 * Экран читает [selected] через collectAsStateWithLifecycle и сбрасывает через [clear]
 * после успешной отправки сообщения (порядок apply → message — в ChatScreen onSend).
 */
class SkillSelection(initial: Set<String> = emptySet()) {

    private val _selected = MutableStateFlow(initial)

    /** Текущий выбор (id навыков, ещё не применённых к контексту). */
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    /** Снимок текущего выбора для синхронного чтения (в тестах и в onSend). */
    val current: Set<String> get() = _selected.value

    fun toggle(id: String) {
        _selected.update { cur -> if (id in cur) cur - id else cur + id }
    }

    fun remove(id: String) {
        _selected.update { it - id }
    }

    fun clear() {
        _selected.value = emptySet()
    }
}
