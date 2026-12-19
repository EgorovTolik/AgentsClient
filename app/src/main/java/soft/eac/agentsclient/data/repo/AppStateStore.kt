package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged // (combine-поток истории — там фильтр уместен)
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.cache.AppDataCache
import soft.eac.agentsclient.data.model.AgentInfo
import soft.eac.agentsclient.data.model.ArchiveState
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.SkillInfo
import soft.eac.agentsclient.data.model.StepStatus
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import kotlin.reflect.KClass

/** Обработчик одного серверного сообщения (приведение типа делает AppStateStore.typed). */
private typealias RepoHandler = (ServerMsg) -> Unit

// ============ Мост к сетевому слою и типы уведомлений ============

/**
 * Результат отправки клиентского сообщения — минимальный мост к data/net WsClient.send
 * (зеркало SendResult из web api.ts: delivered vs queued в outbox).
 */
data class SendOutcome(val delivered: Boolean, val evictedOlder: Boolean = false)

/**
 * Минимальный интерфейс-отправителя для стора (чтобы слой repo не зависел от WsClient):
 * продакшен-вайринг — `WsSender { msg -> wsClient.send(msg) }`.
 */
fun interface WsSender {
    fun send(msg: CliMsg): SendOutcome
}

/** Уведомление агента/системы для тоста (web: notify(text, { sticky })). */
data class AppNotification(val text: String, val sticky: Boolean = false)

/** Состояние подготовки архива контекста (web Sidebar.tsx: ArchiveInfo). */
data class ArchiveStatus(
    val state: ArchiveState,
    val url: String? = null,
    val error: String? = null
)

/**
 * Человекочитаемые решения восстановления (зеркало useServerMessages.ts: DECISION_TEXTS).
 * internal — переиспользуется recovery-модалкой в ui/chat (WP-2.5).
 */
internal val DECISION_TEXTS = mapOf(
    "router_fallback" to "Маршрутизатор не принял решение — передача оркестратору",
    "auto_recover_incomplete" to "Задача не завершена — возврат агенту для продолжения",
    "route_to_router" to "Цепочка прервалась — разбор маршрута через chain-router",
    "orchestrator_check" to "Цепочка прервалась — автопроверка оркестратором"
)

/**
 * Составной стор состояния приложения (репозитории + маршрутизатор WS-событий).
 *
 * Все мутации — по таблице обработчиков web/src/hooks/useServerMessages.ts (строка в строку;
 * ссылки на TS-источник в комментариях к нетривиальным обработчикам). Таблица — KClass-ключи
 * вместо дискриминанта TS (зеркало HandlerTable): каждый из 37 типов ServerMsg либо
 * обработчик, либо явный no-op с причиной.
 *
 * Чистый JVM-слой: без Android/Compose-зависимостей; UI-обвязка (тосты, оверлеи) подписывается
 * на SharedFlow/StateFlow на фазе 2. isMainView из веба здесь всегда true (единственный чат-роут).
 */
class AppStateStore(
    api: MultiagentsApi,
    private val wsSender: WsSender,
    private val scope: CoroutineScope,
    /** Порт стримера сообщений; по умолчанию — реальная [MessageStreamer]. В тестах — фейк. */
    streamer: MessageSink = MessageStreamer(),
    /**
     * Офлайн-кэш чатов (фидбек владельца 19 дек); null = кэш выключен (тесты/превью).
     * Проводка — [wireOfflineCache] в init.
     */
    private val dataCache: AppDataCache? = null,
) {

    // ---------- Состояние: репозитории ----------

    internal val plansRepo = PlansRepo(api, scope, onError = { _notifications.tryEmit(AppNotification(it, sticky = true)) })
    internal val recoveryRepo = RecoveryRepo()

    // ---------- Состояние: стор ----------

    private val _contexts = MutableStateFlow<List<ContextMeta>>(emptyList())

    /**
     * «Живой сервер уже отдавал список контекстов» — защита seed'а офлайн-кэша от легитимно
     * пустого live-списка (все чаты удалены): кэш не должен воскрешать удалённые чаты
     * поверх авторитетного пустого ответа (ревью 78cf035, F-O1).
     */
    private var liveContextsSeen = false

    /** Список контекстов чатов (WS contexts/context_created/renamed/deleted + handoff-патчи). */
    val contexts: StateFlow<List<ContextMeta>> = _contexts.asStateFlow()

    private val _activeCtx = MutableStateFlow<ContextMeta?>(null)
    private val _activeCtxId = MutableStateFlow<String?>(null)

    /** Полный активный контекст (для хедера/планировщика; обновляется вместе с activeCtxId). */
    val activeCtx: StateFlow<ContextMeta?> = _activeCtx.asStateFlow()

    /** ID активного контекста (или null) — актуальное значение на момент события. */
    val activeCtxId: StateFlow<String?> = _activeCtxId.asStateFlow()

    private val _agents = MutableStateFlow<List<AgentInfo>>(emptyList())

    /** Список агентов (WS agents). */
    val agents: StateFlow<List<AgentInfo>> = _agents.asStateFlow()

    private val _skills = MutableStateFlow<List<SkillInfo>>(emptyList())

    /** Список навыков (WS skills). */
    val skills: StateFlow<List<SkillInfo>> = _skills.asStateFlow()

    private val _appliedSkills = MutableStateFlow<List<String>>(emptyList())

    /** Навыки, применённые к активному контексту (skills_applied / context_loaded / context_created). */
    val appliedSkills: StateFlow<List<String>> = _appliedSkills.asStateFlow()

    private val _runnings = MutableStateFlow<Map<String, String>>(emptyMap())

    /** ctxId → agentId активных запусков (run_start/run_end/run_state). */
    val runnings: StateFlow<Map<String, String>> = _runnings.asStateFlow()

    private val _waitingAgents = MutableStateFlow<Map<String, String>>(emptyMap())

    /** ctxId → agentId: цепочка стоит, агент занят в другом чате (chain_waiting). */
    val waitingAgents: StateFlow<Map<String, String>> = _waitingAgents.asStateFlow()

    private val _pendingHandoff = MutableStateFlow<Handoff?>(null)

    /** Подтверждаемая передача (handoff_pending), если активный контекст. */
    val pendingHandoff: StateFlow<Handoff?> = _pendingHandoff.asStateFlow()

    /** Планы контекстов — проеция PlansRepo. */
    val plans: StateFlow<Map<String, Plan?>> get() = plansRepo.plans

    /** Счётчики восстановлений — проекция RecoveryRepo. */
    val recoveryCounts: StateFlow<Map<String, Int>> get() = recoveryRepo.counts

    /** Журнал событий восстановления — проекция RecoveryRepo. */
    val recoveryHistories: StateFlow<Map<String, List<RecoveryEntry>>> get() = recoveryRepo.histories

    private val _archiveStatuses = MutableStateFlow<Map<String, ArchiveStatus>>(emptyMap())

    /** ctxId → состояние подготовки архива (WS archive_status; web useArchiveState). */
    val archiveStatuses: StateFlow<Map<String, ArchiveStatus>> = _archiveStatuses.asStateFlow()

    /** Сообщения активного чата — проекция порта стримера. */
    val messages: StateFlow<List<ChatMessage>> = streamer.messages

    // ---------- Потоки ошибок и уведомлений ----------

    private val _errors = MutableSharedFlow<String>(
        replay = 0, extraBufferCapacity = 16, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )

    /** WS error → оверлей ошибки (web: useErrorOverlay / pushError). */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val _notifications = MutableSharedFlow<AppNotification>(
        replay = 0, extraBufferCapacity = 16, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )

    /** Уведомления агента/системы → тосты (web: notify sticky/non-sticky). */
    val notifications: SharedFlow<AppNotification> = _notifications.asSharedFlow()

    private val _trainingReopened = MutableSharedFlow<String>(
        replay = 0, extraBufferCapacity = 8, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )

    /** training_session_reopened → sessionId (web LearningPage.tsx: перезагрузка списка сессий). */
    val trainingReopened: SharedFlow<String> = _trainingReopened.asSharedFlow()

    private val _messageReceipts = MutableSharedFlow<Unit>(
        replay = 0, extraBufferCapacity = 8, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )

    /** message_received → сброс sentText/input композера (web: setMessageReceipt). */
    val messageReceipts: SharedFlow<Unit> = _messageReceipts.asSharedFlow()

    // ---------- Хелперы ----------

    internal val streamer = streamer

    private fun isActiveCtx(ctxId: String?): Boolean = ctxId != null && _activeCtxId.value == ctxId

    private fun setActiveCtx(c: ContextMeta?) {
        _activeCtx.value = c
        _activeCtxId.value = c?.id
    }

    private fun contextName(ctxId: String): String =
        _contexts.value.firstOrNull { it.id == ctxId }?.name ?: ctxId

    private fun agentName(agentId: String): String? =
        _agents.value.firstOrNull { it.id == agentId }?.name

    /** Отправить клиентское сообщение на сервер (passthrough моста; для UI-фазы 2). */
    fun send(msg: CliMsg): SendOutcome = wsSender.send(msg)

    // ---------- Маршрутизатор ----------

    @Suppress("UNCHECKED_CAST")
    private fun <M : ServerMsg> typed(f: (M) -> Unit): RepoHandler = { f(it as M) }

    /**
     * Таблица обработчиков (зеркало useServerMessages.ts: buildHandlerTable).
     * Ключи — классы sealed-типов ServerMsg; диспетчер — [onWsMessage].
     */
    private val handlers: Map<KClass<out ServerMsg>, RepoHandler> = buildMap {
        put(ServerMsg.AgentsMsg::class, typed<ServerMsg.AgentsMsg> { m -> _agents.value = m.agents })

        put(ServerMsg.SkillsMsg::class, typed<ServerMsg.SkillsMsg> { m -> _skills.value = m.skills })

        // useServerMessages.ts: contexts — setContexts + init recovery/plans + автозагрузка.
        put(ServerMsg.ContextsMsg::class, typed<ServerMsg.ContextsMsg> { m -> onContexts(m) })

        // useServerMessages.ts: context_created — proposal «context-created-broadcast»:
        // prepend идемпотентен по id в обеих ветках; REMOTE-ветка (другой клиент
        // создал чат) НЕ трогает activeCtx/стример/appliedSkills — экран не перехватываем.
        put(ServerMsg.ContextCreatedMsg::class, typed<ServerMsg.ContextCreatedMsg> { m ->
            val isRemote = m.origin == ServerMsg.ContextCreatedOrigin.REMOTE
            _contexts.update { cs ->
                if (cs.any { it.id == m.context.id }) cs else listOf(m.context) + cs
            }
            if (!isRemote) {
                setActiveCtx(m.context)
                streamer.replaceMessages(emptyList())
                _appliedSkills.value = m.context.skills ?: emptyList()
            }
        })

        // useServerMessages.ts: context_renamed — patch в списке + активном контексте.
        put(ServerMsg.ContextRenamedMsg::class, typed<ServerMsg.ContextRenamedMsg> { m ->
            _contexts.update { cs -> cs.map { if (it.id == m.ctxId) it.copy(name = m.name) else it } }
            _activeCtx.update { c -> if (c?.id == m.ctxId) c.copy(name = m.name) else c }
        })

        // useServerMessages.ts: history_truncated — перезапрос истории.
        put(ServerMsg.HistoryTruncatedMsg::class, typed<ServerMsg.HistoryTruncatedMsg> { m ->
            wsSender.send(CliMsg.LoadContext(m.ctxId))
        })

        // useServerMessages.ts: context_loaded (isMainView всегда true здесь — единственный роут).
        put(ServerMsg.ContextLoadedMsg::class, typed<ServerMsg.ContextLoadedMsg> { m -> onContextLoaded(m) })

        // useServerMessages.ts: context_deleted — filter + сброс active/стримера при совпадении.
        put(ServerMsg.ContextDeletedMsg::class, typed<ServerMsg.ContextDeletedMsg> { m ->
            liveContextsSeen = true // живой сервер жив: seed кэша уже не нужен
            val wasActive = isActiveCtx(m.ctxId)
            _contexts.update { cs -> cs.filter { it.id != m.ctxId } }
            if (_activeCtxId.value == m.ctxId) setActiveCtx(null)
            if (wasActive) streamer.replaceMessages(emptyList())
            // Удалённый контекст — чистим его кэш истории, иначе файл остаётся сиротой навсегда
            // (ревью 78cf035, L-1).
            dataCache?.let { cache -> scope.launch { cache.deleteMessages(m.ctxId) } }
        })

        // useServerMessages.ts: message_received — сброс input (только главный чат; он единственный).
        put(ServerMsg.MessageReceivedMsg::class, typed<ServerMsg.MessageReceivedMsg> {
            _messageReceipts.tryEmit(Unit)
        })

        // useServerMessages.ts: message — стримеру; system-роль обновляет activeAgentId контекста.
        put(ServerMsg.MessageMsg::class, typed<ServerMsg.MessageMsg> { m -> onMessage(m) })

        // useServerMessages.ts: message_start/thinking_delta/delta/assistant_end — стримеру
        // только при активном ctx (фильтрация по ctxId — здесь).
        put(ServerMsg.MessageStartMsg::class, typed<ServerMsg.MessageStartMsg> { m ->
            if (isActiveCtx(m.ctxId)) streamer.handleStreamEvent(m)
        })
        put(ServerMsg.DeltaMsg::class, typed<ServerMsg.DeltaMsg> { m ->
            if (isActiveCtx(m.ctxId)) streamer.handleStreamEvent(m)
        })
        put(ServerMsg.ThinkingDeltaMsg::class, typed<ServerMsg.ThinkingDeltaMsg> { m ->
            if (isActiveCtx(m.ctxId)) streamer.handleStreamEvent(m)
        })
        put(ServerMsg.AssistantEndMsg::class, typed<ServerMsg.AssistantEndMsg> { m ->
            if (isActiveCtx(m.ctxId)) streamer.handleStreamEvent(m)
        })

        // useServerMessages.ts: run_start — add runnings + delete waiting[ctxId].
        put(ServerMsg.RunStartMsg::class, typed<ServerMsg.RunStartMsg> { m ->
            _runnings.update { it + (m.ctxId to m.agentId) }
            _waitingAgents.update { w -> w - m.ctxId }
        })

        // useServerMessages.ts: run_end — delete из runnings и waitingAgents.
        put(ServerMsg.RunEndMsg::class, typed<ServerMsg.RunEndMsg> { m ->
            _runnings.update { r -> r - m.ctxId }
            _waitingAgents.update { w -> w - m.ctxId }
        })

        // useServerMessages.ts: run_state — полная замена активных сессий.
        put(ServerMsg.RunStateMsg::class, typed<ServerMsg.RunStateMsg> { m ->
            _runnings.value = m.actives.associate { it.ctxId to it.agentId }
        })

        // useServerMessages.ts: chain_waiting — цепочка стоит, агент занят в другом чате.
        put(ServerMsg.ChainWaitingMsg::class, typed<ServerMsg.ChainWaitingMsg> { m ->
            _waitingAgents.update { it + (m.ctxId to m.agentId) }
        })

        // useServerMessages.ts: queued — позиция в очереди вывода не визуализируется (фаза композера).
        put(ServerMsg.QueuedMsg::class, typed<ServerMsg.QueuedMsg> { /* UI-фаза композера */ })

        // useServerMessages.ts: handoff — patch contexts (activeAgentId=to, handoffs+=);
        // если активный ctx — тот же патч activeCtx + сброс pending.
        put(ServerMsg.HandoffMsg::class, typed<ServerMsg.HandoffMsg> { m -> onHandoff(m) })

        // useServerMessages.ts: handoff_pending — только активный ctx.
        put(ServerMsg.HandoffPendingMsg::class, typed<ServerMsg.HandoffPendingMsg> { m ->
            if (isActiveCtx(m.ctxId)) _pendingHandoff.value = m.handoff
        })

        // useServerMessages.ts: handoff_cancelled — только активный ctx.
        put(ServerMsg.HandoffCancelledMsg::class, typed<ServerMsg.HandoffCancelledMsg> { m ->
            if (isActiveCtx(m.ctxId)) _pendingHandoff.value = null
        })

        // useServerMessages.ts: agent_wait_cancelled — мьютекс агента; в вебе не обрабатывается.
        put(ServerMsg.AgentWaitCancelledMsg::class, typed<ServerMsg.AgentWaitCancelledMsg> {
            /* веб-таблица не обрабатывает; фаза 2 при необходимости */
        })

        // useServerMessages.ts: ask_user — вопрос приходит system-сообщением и рендерится pill'ом;
        // отдельно не обрабатывается (results-web-ui.md §2.8).
        put(ServerMsg.AskUserMsg::class, typed<ServerMsg.AskUserMsg> { /* system-сообщение несёт вопрос */ })

        // useServerMessages.ts: agent_notification — тост только для активного ctx.
        put(ServerMsg.AgentNotificationMsg::class, typed<ServerMsg.AgentNotificationMsg> { m ->
            if (isActiveCtx(m.ctxId)) _notifications.tryEmit(AppNotification(m.message, m.sticky ?: false))
        })

        // useServerMessages.ts: archive_status — статус + sticky-тост «Архив готов»/ошибка.
        put(ServerMsg.ArchiveStatusMsg::class, typed<ServerMsg.ArchiveStatusMsg> { m -> onArchiveStatus(m) })

        // LearningPage.tsx handleMsg: training_session_reopened — сервер авто-переоткрывает
        // завершённую сессию при новом сообщении (index.ts message-handler), страница обучения
        // перезагружает список сессий (loadSessions). Стор не хранит список сессий —
        // эмитим sessionId в flow, экран обучения перечитывает список (WP-6.1).
        put(ServerMsg.TrainingSessionReopenedMsg::class, typed<ServerMsg.TrainingSessionReopenedMsg> { m ->
            _trainingReopened.tryEmit(m.sessionId)
        })

        // useServerMessages.ts: system_notice — в вебе таблица не обрабатывает; пока не показываем.
        put(ServerMsg.SystemNoticeMsg::class, typed<ServerMsg.SystemNoticeMsg> { /* пока не показываем */ })

        // useServerMessages.ts: image — файлы/изображения; фаза файлов (lightbox).
        put(ServerMsg.ImageMsg::class, typed<ServerMsg.ImageMsg> { /* фаза файлов */ })

        // useServerMessages.ts: recovery_started/decision/completed — журнал + тосты активного ctx.
        put(ServerMsg.RecoveryStartedMsg::class, typed<ServerMsg.RecoveryStartedMsg> { m -> onRecoveryStarted(m) })
        put(ServerMsg.RecoveryDecisionMsg::class, typed<ServerMsg.RecoveryDecisionMsg> { m -> onRecoveryDecision(m) })
        put(ServerMsg.RecoveryCompletedMsg::class, typed<ServerMsg.RecoveryCompletedMsg> { m -> onRecoveryCompleted(m) })

        // useServerMessages.ts: plan_created/updated/deleted — PlansRepo reload(resetFirst)/clear.
        put(ServerMsg.PlanCreatedMsg::class, typed<ServerMsg.PlanCreatedMsg> { m ->
            plansRepo.reload(m.ctxId, resetFirst = true)
        })
        put(ServerMsg.PlanUpdatedMsg::class, typed<ServerMsg.PlanUpdatedMsg> { m ->
            plansRepo.reload(m.ctxId)
        })
        put(ServerMsg.PlanDeletedMsg::class, typed<ServerMsg.PlanDeletedMsg> { m ->
            plansRepo.clear(m.ctxId)
        })

        // useServerMessages.ts: error — оверлей ошибки.
        put(ServerMsg.ErrorMsg::class, typed<ServerMsg.ErrorMsg> { m -> _errors.tryEmit(m.message) })

        // useServerMessages.ts: skills_applied — только активный ctx.
        put(ServerMsg.SkillsAppliedMsg::class, typed<ServerMsg.SkillsAppliedMsg> { m ->
            if (isActiveCtx(m.ctxId)) _appliedSkills.value = m.skills
        })
    }

    /** Диспетчер одного серверного сообщения (вход WsClient.incoming). */
    fun onWsMessage(msg: ServerMsg) {
        handlers[msg::class]?.invoke(msg)
    }

    /**
     * Ресинк после реконнекта (зеркало App.tsx handleWsReconnect):
     * перечитать активный контекст (история/раны не потеряны на сервере).
     */
    fun onReconnect() {
        val ctxId = _activeCtxId.value ?: return
        wsSender.send(CliMsg.LoadContext(ctxId))
    }

    // ---------- Обработчики, вынесенные из таблицы (нужна длина > 5 строк) ----------

    /** useServerMessages.ts contexts: setContexts + init заглушек + автозагрузка самого свежего чата. */
    private fun onContexts(m: ServerMsg.ContextsMsg) {
        liveContextsSeen = true // любой живой contexts — авторитетный ответ (включая пустой)
        _contexts.value = m.contexts
        recoveryRepo.initFromContexts(m.contexts)
        plansRepo.initFromContexts(m.contexts, _activeCtxId.value)
        // Автозагрузка самого свежего чата при первом подключении (reduce по lastMessageAt ?? 0).
        if (_activeCtxId.value == null && m.contexts.isNotEmpty()) {
            val latest = m.contexts.reduce { a, b ->
                if ((b.lastMessageAt ?: 0) > (a.lastMessageAt ?: 0)) b else a
            }
            if ((latest.lastMessageAt ?: 0) > 0) {
                wsSender.send(CliMsg.LoadContext(latest.id))
            }
        }
    }

    /** useServerMessages.ts context_loaded: active + messages + skills + recoveryCount + план. */
    private fun onContextLoaded(m: ServerMsg.ContextLoadedMsg) {
        val ctx = m.context
        if (ctx != null) {
            setActiveCtx(ctx)
            streamer.replaceMessages(m.messages)
            _appliedSkills.value = ctx.skills ?: emptyList()
            if (ctx.recoveryCount != null) recoveryRepo.setCount(ctx.id, ctx.recoveryCount)
            // Асинхронно загружаем активный план, если есть activePlanId.
            ctx.activePlanId?.let { planId -> plansRepo.loadForContext(ctx.id, planId) }
        } else {
            _appliedSkills.value = emptyList()
        }
    }

    /** useServerMessages.ts message: стримеру; system-роль → activeAgentId контекста. */
    private fun onMessage(m: ServerMsg.MessageMsg) {
        if (!isActiveCtx(m.ctxId)) return
        streamer.handleStreamEvent(m)
        if (m.message.role == ChatRole.SYSTEM) {
            _activeCtx.update { c ->
                if (c == null) c else c.copy(activeAgentId = m.message.agentId ?: c.activeAgentId)
            }
        }
    }

    /** useServerMessages.ts handoff: патч contexts + активного ctx + сброс pending. */
    private fun onHandoff(m: ServerMsg.HandoffMsg) {
        val h = m.handoff
        _contexts.update { cs ->
            cs.map { c ->
                if (c.id == m.ctxId) c.copy(activeAgentId = h.to, handoffs = c.handoffs + h) else c
            }
        }
        if (!isActiveCtx(m.ctxId)) return
        _activeCtx.update { c ->
            if (c == null) c else c.copy(activeAgentId = h.to, handoffs = c.handoffs + h)
        }
        _pendingHandoff.value = null
    }

    /** useServerMessages.ts archive_status: статус + sticky-тост (скачивание — фаза файлов). */
    private fun onArchiveStatus(m: ServerMsg.ArchiveStatusMsg) {
        _archiveStatuses.update { it + (m.ctxId to ArchiveStatus(m.state, m.url, m.error)) }
        when (m.state) {
            ArchiveState.READY -> if (m.url != null) {
                // В вебе action «Скачать» (downloadUrl); Android — скачивание в фазе файлов.
                _notifications.tryEmit(AppNotification("Архив «${contextName(m.ctxId)}» готов", sticky = true))
            }
            ArchiveState.ERROR -> _notifications.tryEmit(
                AppNotification("Не удалось подготовить архив: ${m.error ?: "ошибка"}", sticky = true)
            )
            else -> Unit
        }
    }

    private fun onRecoveryStarted(m: ServerMsg.RecoveryStartedMsg) {
        recoveryRepo.recordStarted(m)
        if (isActiveCtx(m.ctxId)) {
            _notifications.tryEmit(
                AppNotification(
                    "⚠️ Цепочка прервалась (${m.brokenAgent}) — восстанавливаю (попытка ${m.attempt}/${m.maxAttempts})",
                    sticky = false
                )
            )
        }
    }

    private fun onRecoveryDecision(m: ServerMsg.RecoveryDecisionMsg) {
        recoveryRepo.recordDecision(m)
        if (isActiveCtx(m.ctxId)) {
            val decisionText = DECISION_TEXTS[m.decision] ?: m.decision
            val targetName = m.targetAgent?.let { agentName(it) }
            _notifications.tryEmit(
                AppNotification("🔄 Решение: $decisionText${targetName?.let { " → $it" } ?: ""}", sticky = false)
            )
        }
    }

    private fun onRecoveryCompleted(m: ServerMsg.RecoveryCompletedMsg) {
        recoveryRepo.recordCompleted(m)
        if (m.success) {
            recoveryRepo.setCount(m.ctxId, m.count)
            if (isActiveCtx(m.ctxId)) {
                _notifications.tryEmit(AppNotification("✅ Восстановление цепочки завершено (всего: ${m.count})"))
            }
        } else if (isActiveCtx(m.ctxId)) {
            _notifications.tryEmit(
                AppNotification("❌ Восстановление не удалось: ${m.reason ?: "лимит исчерпан"}", sticky = true)
            )
        }
    }

    // ---------- Публичный API для фазы UI (оптимистичные действия) ----------

    /**
     * Оптимистичная смена статуса шага активного плана (App.tsx handlePlanStepStatus):
     * мгновенный патч + REST setStepStatus + откат при ошибке; ошибка — в notifications.
     */
    fun setPlanStepStatus(ctxId: String, stepId: String, status: StepStatus) {
        scope.launch { plansRepo.setStepStatusOptimistic(ctxId, stepId, status) }
    }

    // ---------- Офлайн-кэш (проводка в конце объявления класса: все flow инициализированы,
    // даже при Unconfined-скоупе тестов лавн-тела читают потоки синхронно) ----------

    init {
        dataCache?.let { wireOfflineCache(it) }
    }

    // ---------- Офлайн-кэш: восстановление + персист ----------

    /**
     * Проводка [AppDataCache] (фидбек владельца 19 дек — офлайн-режим):
     * 1. холодный старт: если список контекстов пуст — заполнить из кэша и восстановить
     *    последний чат с его историей («история видна, потому что пользователь хоть раз заходил»:
     *    история в кэше сохраняется только для заходившихся контекстов);
     * 2. персист контекстов: живой WS `contexts` безусловно перезапишет состояние актуальными
     *    данными; пустой список в кэш НЕ пишем (защита от затирания при гонке);
     * 3. персист истории активного чата: combine(activeCtxId, messages) + distinctUntilChanged
     *    + debounce(800мс) — стриминг не бьёт по диску; дроп дребезга некритичен,
     *    следующее значение перезапишет файл.
     */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private fun wireOfflineCache(cache: AppDataCache) {
        scope.launch {
            val cached = cache.loadContexts()
            // Живой WS мог успеть прислать contexts раньше — тогда кэш не нужен; в том числе
            // легитимно ПУСТЫЙ список (все чаты удалены) — воскрешать кэш нельзя (F-O1).
            if (_contexts.value.isEmpty() && !liveContextsSeen && !cached.isNullOrEmpty()) {
                _contexts.value = cached
                restoreLastChat(cache, cached)
            }
        }
        scope.launch {
            // distinctUntilChanged на StateFlow не нужен: StateFlow сам конфлитит равные
            // значения (==), повторных эмиссий одного списка сюда не придёт.
            contexts.collect { list -> if (list.isNotEmpty()) cache.saveContexts(list) }
        }
        scope.launch {
            combine(activeCtxId, messages) { id, msgs -> id to msgs }
                .distinctUntilChanged()
                .debounce(MESSAGES_SAVE_DEBOUNCE_MS)
                .collect { (id, msgs) ->
                    if (id != null) {
                        cache.saveMessages(id, msgs)
                        cache.saveLastCtxId(id)
                    }
                }
        }
    }

    /** Восстановить последний чат из кэша: active + история (только если активного ещё нет). */
    private suspend fun restoreLastChat(cache: AppDataCache, contexts: List<ContextMeta>) {
        if (_activeCtxId.value != null) return
        val lastId = cache.loadLastCtxId() ?: return
        val meta = contexts.firstOrNull { it.id == lastId } ?: return
        setActiveCtx(meta)
        streamer.replaceMessages(cache.loadMessages(lastId) ?: emptyList())
    }

    internal companion object {
        /** Дребезг записи истории активного чата в кэш (мс; вне main-потока — IO-dispatcher кэша). */
        internal const val MESSAGES_SAVE_DEBOUNCE_MS = 800L
    }
}
