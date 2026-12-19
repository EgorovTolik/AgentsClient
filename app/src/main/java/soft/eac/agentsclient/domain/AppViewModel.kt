package soft.eac.agentsclient.domain

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.TimeSource
import kotlinx.serialization.json.JsonObject
import soft.eac.agentsclient.data.model.AgentDetail
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ContextInfo
import soft.eac.agentsclient.data.model.CreateSkillBody
import soft.eac.agentsclient.data.model.MistakesSession
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.model.SkillBody
import soft.eac.agentsclient.data.model.SkillDetail
import soft.eac.agentsclient.data.model.SkillInfo
import soft.eac.agentsclient.data.model.ProviderModelsResponse
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.ResetResult
import soft.eac.agentsclient.data.model.SessionsState
import soft.eac.agentsclient.data.model.StepStatus
import soft.eac.agentsclient.data.model.SystemConfig
import soft.eac.agentsclient.data.model.ToolGroupsResponse
import soft.eac.agentsclient.data.model.TrainingCreatedResponse
import soft.eac.agentsclient.data.model.TrainingSessionDto
import soft.eac.agentsclient.data.model.UpdateConfigBody
import soft.eac.agentsclient.data.model.WsFile
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.repo.AppStateStore

/** Состояние композера «Отправлено…» до подтверждения сервера (message_received). */
enum class SentState {
    /** Свободно: можно отправлять. */
    IDLE,

    /** Сообщение отправлено, ждём message_received (web: sentText guard + watchdog 15с). */
    SENT_PENDING
}

/** Вложение к сообщению (web InputArea.tsx: AttachedFile; wire-формат — WsFile). */
data class Attachment(
    val filename: String,
    val base64Content: String,
    val sizeBytes: Long,
    val isImage: Boolean,
    val mimeType: String = "application/octet-stream",
)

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
    /**
     * Ожидание таймаута watchdog'а подтверждения (web: SENT_TEXT_ACK_TIMEOUT_MS = 15с).
     * Инъектируемо для тестов (виртуальный «clock» без глобального delay); в продакшене — delay.
     */
    private val watchdogWait: suspend () -> Unit = { delay(SENT_ACK_TIMEOUT_MS) },
    /**
     * Fetcher find-or-create сессии «Работы над ошибками» (POST /api/mistakes/sessions).
     * Инъектируем ради JVM-теста in-flight дедупа: два параллельных вызова = один fetch.
     */
    private val mistakesSessionFetch: suspend (String) -> MistakesSession = { api.mistakesSession(it) },
    /**
     * Живое обновление кредов подключения: замыкание фабрики, которое пишет в тот же
     * creds-holder (откуда динамически читают urlProvider/tokenProvider RestClient/WsClient)
     * и пересобирает WS-сессию под новый адрес. По умолчанию — no-op (тесты/превью).
     */
    private val credentialsSink: (url: String, token: String) -> Unit = { _, _ -> },
    /**
     * Минимальное висение amber-баннера handoff_pending (фидбек владельца 19 дек №7).
     * Инъектируемо для JVM-теста окна удержания (короткий отрезок вместо 12с).
     */
    private val handoffBannerMinVisibleMs: Long = HANDOFF_BANNER_MIN_VISIBLE_MS,
) : ViewModel() {

    companion object {
        /** Сколько ждём ack от сервера до тоста-предупреждения (web ChatCore.tsx). */
        internal const val SENT_ACK_TIMEOUT_MS = 15_000L

        /** Тексты композерных тостов (web ChatCore.tsx useChatSend). */
        internal const val NOTICE_WATCHDOG = "Сервер не подтвердил доставку — можно отправить повторно"
        internal const val NOTICE_OFFLINE_QUEUED = "Нет соединения — сообщение в очереди"
        internal const val NOTICE_OUTBOX_EVICTED = "Очередь переполнена — самое старое сообщение удалено"

        /** Текст-заглушка при отправке одного файла без текста (web useChatSend). */
        internal const val FILE_ONLY_TEXT = "Посмотри на файл"

        /** Тосты офлайн-режима (фидбек владельца 19 дек: сервер недоступен). */
        internal const val NOTICE_SERVER_DOWN = "Сервер недоступен — показаны офлайн-данные"
        internal const val NOTICE_SERVER_UP = "Соединение с сервером восстановлено"

        /**
         * Минимальное время висения amber-баннера handoff_pending (фидбек владельца
         * 19 дек №7: сервер гасит pending сразу по завершении хода — форма исчезала
         * раньше, чем её можно прочитать; просил «в 4 раза дольше», у баннера всё
         * равно есть кнопка досрочного закрытия).
         */
        internal const val HANDOFF_BANNER_MIN_VISIBLE_MS = 12_000L
    }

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
    val recoveryHistories get() = store.recoveryHistories

    /**
     * Баннер передачи с окном удержания: [store.pendingHandoff] + минимальное время
     * висения [HANDOFF_BANNER_MIN_VISIBLE_MS]. Досрочная отмена пользователем и
     * смена контекста гасят баннер мгновенно.
     */
    private val _handoffBanner = MutableStateFlow<Handoff?>(null)
    val handoffBanner: StateFlow<Handoff?> = _handoffBanner.asStateFlow()

    private var hideHandoffJob: Job? = null
    private var handoffShownAt: TimeSource.Monotonic.ValueTimeMark? = null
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

    private val _notices = MutableSharedFlow<String>(
        replay = 0, extraBufferCapacity = 16, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    /** Тосты композера (offline-очередь, evictedOlder, watchdog-таймаут) → Snackbar. */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    /** Активный watchdog-таймер подтверждения; отменяется на receipt/новой отправке. */
    private var watchdogJob: Job? = null

    // ---------- Проводка WS → стор (после инициализации всех полей состояния) ----------

    init {
        scope.launch { ws.incoming.collect { store.onWsMessage(it) } }
        scope.launch { ws.reconnectEvents.collect { store.onReconnect() } }
        scope.launch { ws.connection.collect { onWsConnectionState(it) } }
        // message_received (web: setMessageReceipt) — сброс «Отправлено…» + гашение watchdog.
        scope.launch {
            store.messageReceipts.collect {
                watchdogJob?.cancel()
                watchdogJob = null
                _sentState.value = SentState.IDLE
            }
        }
        // Баннер handoff: новая передача — показать и засечь время; серверный сброс
        // (handoff / handoff_cancelled) — не гасить раньше минимума; смена контекста —
        // скрыть немедленно (баннер принадлежит контексту).
        scope.launch { store.activeCtxId.collect { hideHandoffBannerNow() } }
        scope.launch {
            store.pendingHandoff.collect { h ->
                if (h != null) {
                    hideHandoffJob?.cancel()
                    hideHandoffJob = null
                    handoffShownAt = TimeSource.Monotonic.markNow()
                    _handoffBanner.value = h
                } else if (_handoffBanner.value != null) {
                    scheduleHandoffBannerHide()
                }
            }
        }
    }

    // ---------- Состояние соединения и офлайн-тосты (фидбек 19 дек) ----------

    /**
     * Тост «вниз» уже показан для текущего офлайн-эпизода. Сбрасывается на CONNECTED —
     * так backoff-цикл WsClient (CONNECTING→DISCONNECTED на каждой неудачной попытке) не спамит:
     * один тост DOWN на эпизод, включая холодный старт офлайн (первый DISCONNECTED без
     * предшествующего CONNECTED тоже показывает тост).
     */
    private var offlineNoticeShown = false

    /** Точка статуса соединения: зеркало в [_connection] + ровно один DOWN/UP-тост на эпизод. */
    private fun onWsConnectionState(state: WsConnState) {
        _connection.value = state
        when (state) {
            WsConnState.CONNECTED -> if (offlineNoticeShown) {
                offlineNoticeShown = false
                _notices.tryEmit(NOTICE_SERVER_UP)
            }

            WsConnState.DISCONNECTED -> if (!offlineNoticeShown) {
                offlineNoticeShown = true
                _notices.tryEmit(NOTICE_SERVER_DOWN)
            }

            WsConnState.CONNECTING -> Unit
        }
    }

    // ---------- Действия ----------

    /**
     * Живое обновление кредов подключения ([updateCredentials] wiring: смена сервера/токена
     * в SettingsScreen или новый эмисс DataStore). Пишет в creds-holder живого VM через
     * [credentialsSink]; провайдеры WsClient/RestClient перечитают их на следующей попытке,
     * а сокет со СТАРЫМ адресом пересоберётся немедленно.
     *
     * Зачем: `remember(serverUrl, token)` + ViewModelProvider при смене настроек возвращает
     * КЭШИРОВАННЫЙ VM — фабрика не пересоздаётся, и первый (пустой) эмисс DataStore запечатывал
     * креды первого создания навсегда («Unable to resolve host»). AppRoot дёргает этот метод
     * из LaunchedEffect(serverUrl, token).
     */
    fun updateCredentials(url: String, token: String) {
        credentialsSink(url, token)
    }

    /** Выбрать контекст: load_context; store сделает активным по context_loaded. */
    fun selectContext(id: String) {
        ws.send(CliMsg.LoadContext(id))
    }

    /**
     * Отправить текст (+ вложения) в активный контекст (web App.tsx handleSend /
     * ChatCore.tsx useChatSend): SENT_PENDING до message_received, watchdog 15с с тостом
     * и разблокировкой; evictedOlder — мгновенная разблокировка + инфо-тост; offline — тост
     * «в очереди» (отправка всё равно уходит через outbox).
     *
     * @return true — сообщение dispatched (состояние композера трогать/чистить); false — no-op.
     */
    fun sendText(text: String, attachments: List<Attachment> = emptyList()): Boolean {
        val ctxId = store.activeCtxId.value ?: return false
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return false
        _sentState.value = SentState.SENT_PENDING
        val result = ws.send(
            CliMsg.Message(
                ctxId = ctxId,
                text = trimmed.ifEmpty { FILE_ONLY_TEXT },
                files = attachments.takeIf { it.isNotEmpty() }?.map { WsFile(it.filename, it.base64Content) },
            )
        )
        // offline-guard в вебе только тостит (WP-R2b/D1): сообщение идёт в outbox и уйдёт при реконнекте.
        if (!result.delivered && !result.evictedOlder) _notices.tryEmit(NOTICE_OFFLINE_QUEUED)
        if (result.evictedOlder) {
            // Веб: current НЕ потерян (в outbox), вытеснено старое — сбрасываем sentText + инфо-тост.
            watchdogJob?.cancel()
            watchdogJob = null
            _sentState.value = SentState.IDLE
            _notices.tryEmit(NOTICE_OUTBOX_EVICTED)
        } else {
            armWatchdog()
        }
        return true
    }

    /** Обрезать историю активного контекста с [fromIndex] ВКЛЮЧАЯ саму запись
     * (web ChatComponent.tsx handleTruncate → truncate_history; сервер шлёт history_truncated,
     * стор перезапрашивает контекст — хвост отрезается и на клиенте тоже). */
    fun truncateHistory(fromIndex: Int) {
        store.activeCtxId.value?.let { ws.send(CliMsg.TruncateHistory(ctxId = it, fromIndex = fromIndex)) }
    }

    /**
     * Watchdog подтверждения (web ChatCore.tsx useEffect): если через [SENT_ACK_TIMEOUT_MS]
     * всё ещё SENT_PENDING — тост + разблокировка композера. Перезаводится на каждой отправке,
     * гасится на message_received.
     */
    private fun armWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            watchdogWait()
            if (_sentState.value == SentState.SENT_PENDING) {
                _sentState.value = SentState.IDLE
                _notices.tryEmit(NOTICE_WATCHDOG)
            }
        }
    }

    /** Прервать текущий запуск активного контекста (CliMsg.Abort). */
    fun abortCurrentRun() {
        store.activeCtxId.value?.let { ws.send(CliMsg.Abort(it)) }
    }

    // ---------- Действия sidebar/drawer (WP-2.5) ----------

    /**
     * Создать новый чат (CliMsg.CreateContext; web Sidebar onCreateContext). Результат —
     * context_created из WS: стор сам применит prepend + setActiveCtx, здесь ждать нечего.
     */
    fun createChat() {
        ws.send(CliMsg.CreateContext())
    }

    /**
     * Ручное обновление списка контекстов (pull-to-refresh в drawer): сервер ответит
     * событием `contexts`, стор заменит список целиком. Межклиентский синк покрывает
     * рассылка context_created с origin (реализована на сервере, см.
     * docs/server-proposals/context-created-broadcast.md); это — ручной рефреш.
     */
    fun refreshContexts() {
        ws.send(CliMsg.ListContexts)
    }

    /** Переименовать контекст (CliMsg.RenameContext); стор применит context_renamed из WS. */
    fun renameContext(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) ws.send(CliMsg.RenameContext(ctxId = id, name = trimmed))
    }

    /** Удалить контекст (CliMsg.DeleteContext); стор применит context_deleted из WS. */
    fun deleteContext(id: String) {
        ws.send(CliMsg.DeleteContext(id))
    }

    /** Подготовить архив контекста (CliMsg.PrepareArchive; web App onPrepareArchive). */
    fun prepareArchive(ctxId: String) {
        ws.send(CliMsg.PrepareArchive(ctxId))
    }

    /** Отменить подтверждаемую передачу активного контекста (cancel_handoff). */
    fun cancelPendingHandoff() {
        // Кнопка «✕ Отменить» — досрочное закрытие: баннер гасим сразу, не ждём окна.
        hideHandoffBannerNow()
        store.activeCtxId.value?.let { ws.send(CliMsg.CancelHandoff(it)) }
    }

    /** Скрыть баннер handoff немедленно (смена контекста / отмена пользователем). */
    private fun hideHandoffBannerNow() {
        hideHandoffJob?.cancel()
        hideHandoffJob = null
        handoffShownAt = null
        _handoffBanner.value = null
    }

    /** Сервер снял pending — дотянуть висение до минимума [HANDOFF_BANNER_MIN_VISIBLE_MS]. */
    private fun scheduleHandoffBannerHide() {
        val shownAt = handoffShownAt ?: run { _handoffBanner.value = null; return }
        val remainingMs = (handoffBannerMinVisibleMs - shownAt.elapsedNow().inWholeMilliseconds)
            .coerceAtLeast(0L)
        hideHandoffJob?.cancel()
        hideHandoffJob = scope.launch {
            delay(remainingMs)
            // Новая передача за время ожидания перекрывается своим collect'ом.
            _handoffBanner.value = null
            handoffShownAt = null
        }
    }

    // ---------- Планы (WP-3.1) ----------

    /**
     * Активный план контекста (plans[activeCtxId]). null — плана нет / ещё загружается;
     * заглушка «Загрузка…» ставится PlansRepo.loadForContext при context_loaded.
     */
    fun activePlan(): Plan? = store.activeCtxId.value?.let { store.plans.value[it] }

    /**
     * Оптимистичная смена статуса шага активного плана (App.tsx handlePlanStepStatus →
     * PlansRepo.setStepStatusOptimistic: мгновенный патч + REST + откат; ошибка — sticky-тост).
     * No-op, если активный контекст не выбран.
     */
    fun setStepStatus(stepId: String, status: StepStatus) {
        val ctxId = store.activeCtxId.value ?: return
        store.setPlanStepStatus(ctxId, stepId, status)
    }

    // ---------- Агенты (WP-4.1) ----------

    private val _tools = MutableStateFlow<ToolGroupsResponse?>(null)

    /** Список групп pi-инструментов (GET /api/tools); null — ещё не загружен/ошибка. Кэш в VM. */
    val tools: StateFlow<ToolGroupsResponse?> = _tools.asStateFlow()

    /**
     * Ленивая загрузка pi-инструментов при первом входе на экран #/agents: кэш в VM
     * (повторный вызов — no-op). Ошибку гасит экран (секция инструментов просто пустеет,
     * как web console.warn в AgentEditor.tsx).
     */
    suspend fun ensureTools(): ToolGroupsResponse? {
        _tools.value?.let { return it }
        return runCatching { api.tools() }.getOrNull()?.also { _tools.value = it }
    }

    /** Принудительный перезапрос pi-инструментов (web refreshTools: POST /api/tools/refresh). */
    suspend fun reloadTools(): Result<ToolGroupsResponse> =
        runCatching { api.refreshTools() }.onSuccess { _tools.value = it }

    /** Детали агента (GET /api/agents/:id/detail). */
    suspend fun agentDetail(id: String): AgentDetail = api.agentDetail(id)

    /**
     * PUT /api/agents/:id патчем «как есть» (updateAgentRaw; dirty-diff строит AgentPatchBuilder).
     * Успех подтверждается серверным WS-событием agents → store.agents обновится сам.
     */
    suspend fun saveAgentPatch(id: String, patch: JsonObject) {
        api.updateAgentRaw(id, patch)
    }

    // ---------- Системные настройки (WP-5.1) ----------

    /** GET /api/config — конфигурация проекта (ключи/apiKey/authToken маскируются «***»; server config.ts). */
    suspend fun systemConfig(): SystemConfig = api.config()

    /** PUT /api/config (merge-семантика; тело строит dirty-diff формы — только изменённые поля). */
    suspend fun saveSystemConfig(body: UpdateConfigBody) {
        api.saveConfig(body)
    }

    /** GET /api/providers/:id/models — модели провайдера (флаги stale/error/cached — web SettingsPage). */
    suspend fun providerModels(id: String): ProviderModelsResponse = api.providerModels(id)

    /** GET /api/sessions — статус сессий (busy + активные пары ctxId/agentId). */
    suspend fun sessionsState(): SessionsState = api.sessions()

    /** POST /api/sessions/reset — полный сброс в-памяти сессий агентов; 409 пока есть активные запуски. */
    suspend fun resetAllSessions(): ResetResult = api.resetSessions()

    // ---------- Навыки (WP-4.2) ----------

    /** Список навыков (GET /api/skills). Экран держит локальную копию: store.skills обновляется WS-событием skills сервера. */
    suspend fun refreshSkills(): List<SkillInfo> = api.skills()

    /** Детали навыка (GET /api/skills/:id/detail). */
    suspend fun skillDetail(id: String): SkillDetail = api.skillDetail(id)

    /** POST /api/skills — создать навык (web SkillsPage save: isNew → POST с полным телом). */
    suspend fun createSkill(body: CreateSkillBody): SkillDetail = api.createSkill(body)

    /** PUT /api/skills/:id — обновить навык (merge-семантика сервера; files опускаются — файлы сохраняются на диске). */
    suspend fun updateSkill(id: String, body: SkillBody): SkillDetail = api.updateSkill(id, body)

    /** DELETE /api/skills/:id. Успех подтверждается серверным WS-событием skills → store.skills. */
    suspend fun deleteSkill(id: String) {
        api.deleteSkill(id)
    }

    /**
     * Применить навыки к активному контексту (web App.tsx applySkills → WS apply_skills).
     * Пустой выбор и отсутствие активного контекста — no-op (без send).
     * Обработка результата как в [sendText]: offline — тост «в очереди» (сообщение уйдёт через outbox),
     * evictedOlder — инфо-тост об удалении самого старого сообщения.
     *
     * @return true — сообщение dispatched (состояние композера можно сбрасывать); false — no-op.
     */
    fun applySkills(ids: List<String>): Boolean {
        val ctxId = store.activeCtxId.value ?: return false
        if (ids.isEmpty()) return false
        val result = ws.send(CliMsg.ApplySkills(ctxId = ctxId, skills = ids))
        // offline-guard в вебе только тостит (WP-R2b/D1): сообщение идёт в outbox и уйдёт при реконнекте.
        if (!result.delivered && !result.evictedOlder) _notices.tryEmit(NOTICE_OFFLINE_QUEUED)
        if (result.evictedOlder) _notices.tryEmit(NOTICE_OUTBOX_EVICTED)
        return true
    }

    // ---------- Обучение (WP-6.1; web LearningPage.tsx) ----------

    private val _trainingSessions = MutableStateFlow<List<TrainingSessionDto>>(emptyList())

    /** Список сессий обучения текущего агента (refreshTrainingSessions); свежие сверху (сервер). */
    val trainingSessions: StateFlow<List<TrainingSessionDto>> = _trainingSessions.asStateFlow()

    /** training_session_reopened → sessionId (экран обучения перечитывает список — как loadSessions в вебе). */
    val trainingReopened: SharedFlow<String> get() = store.trainingReopened

    /** Контекст, активный до входа в обучающую сессию (восстановление при выходе). */
    private var prevCtxBeforeLearning: String? = null

    /** GET /api/training/agents/:agentId/sessions — список сессий агента + кэш в VM. */
    suspend fun refreshTrainingSessions(agentId: String): List<TrainingSessionDto> {
        val list = api.trainingSessionsForAgent(agentId)
        _trainingSessions.value = list
        return list
    }

    /** POST /api/training/sessions/:agentId — новая сессия; переход на детальный экран — в UI. */
    suspend fun createTrainingSession(agentId: String): TrainingCreatedResponse =
        api.createTrainingSession(agentId)

    /**
     * POST .../complete + локальный патч completed=true (веб перезагружает список через
     * loadSessions — здесь детерминированный локальный патч, результат тот же).
     */
    suspend fun completeTrainingSession(id: String) {
        api.completeTrainingSession(id)
        _trainingSessions.update { list -> list.map { if (it.id == id) it.copy(completed = true) else it } }
    }

    /** PUT .../rename + локальный патч имени (веб — loadSessions после REST). */
    suspend fun renameTrainingSession(id: String, name: String) {
        val trimmed = name.trim()
        api.renameTrainingSession(id, trimmed)
        _trainingSessions.update { list -> list.map { if (it.id == id) it.copy(name = trimmed) else it } }
    }

    /** DELETE .../:sessionId + локальное удаление из списка. */
    suspend fun deleteTrainingSession(id: String) {
        api.deleteTrainingSession(id)
        _trainingSessions.update { list -> list.filter { it.id != id } }
    }

    /**
     * Вход в детальный экран сессии обучения: WS load_context(sessionId) делает её
     * активным контекстом стора (история + стрим delta идут через общий стор — как в
     * LearningPage.tsx через api.send({type:"load_context"})); предыдущий активный
     * контекст запоминается для восстановления при выходе ([closeLearningSession]).
     */
    fun openLearningSession(sessionId: String) {
        val current = store.activeCtxId.value
        if (current != sessionId && prevCtxBeforeLearning == null) {
            prevCtxBeforeLearning = current
        }
        ws.send(CliMsg.LoadContext(sessionId))
    }

    /** Выход с детального экрана: восстановить главный чат повторным load_context (идемпотентно). */
    fun closeLearningSession() {
        val prev = prevCtxBeforeLearning ?: return
        prevCtxBeforeLearning = null
        ws.send(CliMsg.LoadContext(prev))
    }

    /** Перечитать размеры контекстов (заготовка для drawer; ошибки — тосты в волне 2). */
    fun refreshContextSizes() {
        scope.launch(Dispatchers.IO) {
            runCatching { api.contextSizes() }
                .onSuccess { _contextSizes.value = it }
                // Ошибка REST при заготовке молча игнорируется: тосты — волна 2.
        }
    }

    // ---------- Работа над ошибками (WP-6.2; web MistakesPage.tsx + hooks/useFlowManagerApi.ts) ----------

    /** Мьютекс карты in-flight дедупа создания сессий. */
    private val mistakesInFlightLock = Any()

    /** Карта in-flight Deferred по ключу [mistakesDedupKey] (см. [ensureMistakesSession]). */
    private val mistakesInFlight = mutableMapOf<String, Deferred<Result<MistakesSession>>>()

    /**
     * In-flight find-or-create на analyzedCtxId (зеркало sessionPromiseRef в
     * useFlowManagerApi.ts + серверный inFlight-кэш в server/src/api/mistakes.ts):
     * повторный вход на том же ctxId переиспользует Deferred первого вызова —
     * второй POST не отправляется. Результат — [Result] (ошибки 4xx/5xx показывает экран).
     */
    suspend fun ensureMistakesSession(analyzedCtxId: String): Result<MistakesSession> {
        val id = analyzedCtxId.trim()
        val key = mistakesDedupKey(id)
        val deferred = synchronized(mistakesInFlightLock) {
            mistakesInFlight[key] ?: scope.async { runCatching { mistakesSessionFetch(id) } }
                .also { d ->
                    mistakesInFlight[key] = d
                    d.invokeOnCompletion {
                        synchronized(mistakesInFlightLock) {
                            if (mistakesInFlight[key] === d) mistakesInFlight.remove(key)
                        }
                    }
                }
        }
        val result = deferred.await()
        // Страховка от гонки «завершился до регистрации обработчика» (Unconfined-тесты).
        synchronized(mistakesInFlightLock) {
            if (mistakesInFlight[key] === deferred) mistakesInFlight.remove(key)
        }
        return result
    }

    /**
     * Отправить сообщение в контекст mistakes-сессии ЯВНЫМ ctxId (web handleFlowSend:
     * общий сокет/api.send, не активный контекст главного чата). Тосты offline/evicted —
     * те же константы, что у [sendText]; watchdog композера здесь не армится — pending-guard
     * ведёт экран по assistant_end/message_received сессии (как web flowSentText).
     *
     * @return результат отправки (delivered/evictedOlder) либо null — no-op (пустой ввод).
     */
    fun sendMistakesMessage(
        sessionCtxId: String,
        text: String,
        attachments: List<Attachment> = emptyList(),
    ): WsSendResult? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return null
        val result = ws.send(
            CliMsg.Message(
                ctxId = sessionCtxId,
                text = trimmed.ifEmpty { FILE_ONLY_TEXT },
                files = attachments.takeIf { it.isNotEmpty() }?.map { WsFile(it.filename, it.base64Content) },
            )
        )
        // offline-guard как в sendText (WP-R2b/D1): сообщение уходит через outbox при реконнекте.
        if (!result.delivered && !result.evictedOlder) _notices.tryEmit(NOTICE_OFFLINE_QUEUED)
        if (result.evictedOlder) _notices.tryEmit(NOTICE_OUTBOX_EVICTED)
        return result
    }

    /** Прервать запуск на ctxId сессии Mistakes (web onAbort: ctxId сессии ?? analyzedCtxId). */
    fun abortMistakesRun(ctxId: String) {
        ws.send(CliMsg.Abort(ctxId))
    }

    /**
     * Общий входящий поток серверных сообщений — экран Mistakes фильтрует его по ctxId
     * сессии (web useFlowManagerApi: api.subscribe + msg.ctxId !== sessionId → return).
     * Стор игнорирует события чужого ctx, так что двойная подписка безопасна.
     */
    val wsIncoming: SharedFlow<ServerMsg> get() = ws.incoming

    /** Метаданные анализируемого контекста (GET /api/contexts/:id; web getJSON в MistakesPage). */
    suspend fun contextInfo(id: String): ContextInfo = api.contextMeta(id)

    /** История сообщений контекста через REST (GET /api/contexts/:id/messages). */
    suspend fun contextHistory(id: String): List<ChatMessage> = api.contextMessages(id)

    // ---------- Закрытие графа (сетевой клиент создаёт фабрика AppRoot) ----------

    internal var graphCloser: (() -> Unit)? = null

    override fun onCleared() {
        graphCloser?.invoke()
        graphCloser = null
        super.onCleared()
    }
}
