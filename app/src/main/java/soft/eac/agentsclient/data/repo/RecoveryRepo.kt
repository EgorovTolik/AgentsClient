package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.ServerMsg

/** Тип записи журнала восстановления (RecoveryHistoryModal.tsx: RecoveryEntry["event"]). */
enum class RecoveryEventType { STARTED, DECISION, COMPLETED }

/**
 * Запись журнала событий восстановления цепочки
 * (зеркало web/src/components/RecoveryHistoryModal.tsx: RecoveryEntry).
 */
data class RecoveryEntry(
    val ts: Long,
    val event: RecoveryEventType,
    val brokenAgent: String? = null,
    val attempt: Int? = null,
    val maxAttempts: Int? = null,
    val decision: String? = null,
    val targetAgent: String? = null,
    val success: Boolean? = null,
    val reason: String? = null
)

/**
 * Состояние восстановления цепочки: счётчики + журнал событий по контекстам.
 * Зеркало web/src/hooks/useRecoveryState.ts (counts + histories).
 */
class RecoveryRepo(
    /** Часы для записей журнала — инъекция ради детерминированных тестов. */
    private val nowMillis: () -> Long = System::currentTimeMillis
) {

    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** ctxId → число завершённых восстановлений цепочки. */
    val counts: StateFlow<Map<String, Int>> = _counts.asStateFlow()

    private val _histories = MutableStateFlow<Map<String, List<RecoveryEntry>>>(emptyMap())

    /** ctxId → журнал событий восстановления (для RecoveryHistoryModal). */
    val histories: StateFlow<Map<String, List<RecoveryEntry>>> = _histories.asStateFlow()

    /** Инициализация счётчиков из context.json (событие WS `contexts`). */
    fun initFromContexts(contexts: List<ContextMeta>) {
        _counts.value = contexts.filter { it.recoveryCount != null && it.recoveryCount != 0 }
            .associate { it.id to it.recoveryCount!! }
    }

    /** Установить счётчик восстановлений контекста (context_loaded / recovery_completed). */
    fun setCount(ctxId: String, count: Int) {
        _counts.update { it + (ctxId to count) }
    }

    fun recordStarted(msg: ServerMsg.RecoveryStartedMsg) {
        appendEntry(
            msg.ctxId,
            RecoveryEntry(
                ts = nowMillis(),
                event = RecoveryEventType.STARTED,
                brokenAgent = msg.brokenAgent,
                attempt = msg.attempt,
                maxAttempts = msg.maxAttempts
            )
        )
    }

    fun recordDecision(msg: ServerMsg.RecoveryDecisionMsg) {
        appendEntry(
            msg.ctxId,
            RecoveryEntry(
                ts = nowMillis(),
                event = RecoveryEventType.DECISION,
                decision = msg.decision,
                targetAgent = msg.targetAgent
            )
        )
    }

    fun recordCompleted(msg: ServerMsg.RecoveryCompletedMsg) {
        appendEntry(
            msg.ctxId,
            RecoveryEntry(
                ts = nowMillis(),
                event = RecoveryEventType.COMPLETED,
                success = msg.success,
                reason = msg.reason
            )
        )
    }

    private fun appendEntry(ctxId: String, entry: RecoveryEntry) {
        _histories.update { h -> h + (ctxId to ((h[ctxId] ?: emptyList()) + entry)) }
    }
}
