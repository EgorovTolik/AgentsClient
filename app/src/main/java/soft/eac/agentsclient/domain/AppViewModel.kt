package soft.eac.agentsclient.domain

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.repo.AppStateStore

/** Состояние композера «Отправлено…» до подтверждения сервера (message_received). */
enum class SentState { IDLE, SENT }

/**
 * Единый AppViewModel-фасад над [AppStateStore]: один WS-сокет и один стор на приложение.
 * Всё состояние экранов — делегированные StateFlow стора; действия — тонкие методы поверх
 * [WsClientPort] / store. Инициализация VM подписывает входящий поток сокета на
 * store.onWsMessage и ресинк store.onReconnect по reconnect-событиям.
 *
 * @param scope скоуп корутин подписок; по умолчанию viewModelScope, в JVM-тестах — Unconfined.
 */
class AppViewModel(
    private val store: AppStateStore,
    private val ws: WsClientPort,
    private val api: MultiagentsApi,
    injectedScope: CoroutineScope? = null,
) : ViewModel() {

    /** Скоуп подписок: переданный (тесты — Unconfined) или viewModelScope (продакшен). */
    private val scope: CoroutineScope = injectedScope ?: viewModelScope

    // ---------- Делегированные потоки стора ----------

    val contexts get() = store.contexts
    val activeCtx get() = store.activeCtx
    val activeCtxId get() = store.activeCtxId
    val messages get() = store.messages
    val agents get() = store.agents
    val skills get() = store.skills
    val appliedSkills get() = store.appliedSkills
    val runnings get() = store.runnings
    val waitingAgents get() = store.waitingAgents
    val pendingHandoff get() = store.pendingHandoff
    val recoveryCounts get() = store.recoveryCounts
    val plans get() = store.plans
    val archiveStatuses get() = store.archiveStatuses
    val errors get() = store.errors
    val notifications get() = store.notifications

    // ---------- Состояние самого VM ----------

    private val _connection = MutableStateFlow(WsConnState.CONNECTING)

    /** Текущее состояние WS-соединения (статус-точка в хедере — волна 3). */
    val connection: StateFlow<WsConnState> = _connection.asStateFlow()

    private val _sentState = MutableStateFlow(SentState.IDLE)

    /** «Отправлено…» композера: SENT после sendText до message_received. */
    val sentState: StateFlow<SentState> = _sentState.asStateFlow()

    private val _contextSizes = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Размеры контекстов (GET /api/context-sizes; drawer — волна 3). */
    val contextSizes: StateFlow<Map<String, Long>> = _contextSizes.asStateFlow()

    // ---------- Проводка WS → стор (после инициализации всех полей состояния) ----------

    init {
        scope.launch { ws.incoming.collect { store.onWsMessage(it) } }
        scope.launch { ws.reconnectEvents.collect { store.onReconnect() } }
        scope.launch { ws.connection.collect { _connection.value = it } }
        // message_received (web: setMessageReceipt) — сброс «Отправлено…».
        scope.launch { store.messageReceipts.collect { _sentState.value = SentState.IDLE } }
    }

    // ---------- Действия ----------

    /** Выбрать контекст: load_context; store сделает активным по context_loaded. */
    fun selectContext(id: String) {
        ws.send(CliMsg.LoadContext(id))
    }

    /** Отправить текст в активный контекст; состояние SENT до подтверждения сервера. */
    fun sendText(text: String) {
        val ctxId = store.activeCtxId.value ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        ws.send(CliMsg.Message(ctxId = ctxId, text = trimmed))
        _sentState.value = SentState.SENT
    }

    /** Прервать текущий запуск активного контекста (CliMsg.Abort). */
    fun abortCurrentRun() {
        store.activeCtxId.value?.let { ws.send(CliMsg.Abort(it)) }
    }

    /** Отменить подтверждаемую передачу активного контекста (cancel_handoff). */
    fun cancelPendingHandoff() {
        store.activeCtxId.value?.let { ws.send(CliMsg.CancelHandoff(it)) }
    }

    /** Перечитать размеры контекстов (заготовка для drawer; ошибки — тосты в волне 2). */
    fun refreshContextSizes() {
        scope.launch(Dispatchers.IO) {
            runCatching { api.contextSizes() }
                .onSuccess { _contextSizes.value = it }
                // Ошибка REST при заготовке молча игнорируется: тосты — волна 2.
        }
    }

    // ---------- Закрытие графа (сетевой клиент создаёт фабрика AppRoot) ----------

    internal var graphCloser: (() -> Unit)? = null

    override fun onCleared() {
        graphCloser?.invoke()
        graphCloser = null
        super.onCleared()
    }
}