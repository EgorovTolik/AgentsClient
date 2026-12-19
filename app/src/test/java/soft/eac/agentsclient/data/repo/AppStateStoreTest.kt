package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient

/**
 * Тесты составного стора с фейковыми wsSender/api/sink: маршрутизация ключевых событий —
 * зеркало useServerMessages.ts (автозагрузка, run-состояния, handoff, skills_applied, error).
 */
class AppStateStoreTest {

    private lateinit var scope: CoroutineScope
    private lateinit var sender: FakeSender
    private lateinit var sink: FakeSink
    private lateinit var store: AppStateStore

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        sender = FakeSender()
        sink = FakeSink()
        // REST не дёргается в этих тестах (activePlanId == null во всех контекстах).
        val api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        store = AppStateStore(api, sender, scope, sink)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    // ---------- фикстуры ----------

    private fun ctx(id: String, lastMessageAt: Long? = 1L, activePlanId: String? = null) =
        ContextMeta(
            id = id, name = "Ctx-$id", createdAt = 0, activeAgentId = "a1",
            lastMessageAt = lastMessageAt, activePlanId = activePlanId
        )

    private fun handoff(to: String = "a2") =
        Handoff(from = "a1", to = to, reason = "r", ts = 1)

    private fun loadedContext(ctx: ContextMeta, messages: List<ChatMessage> = emptyList()) =
        ServerMsg.ContextLoadedMsg(context = ctx, messages = messages)

    // ---------- context_created (proposal «context-created-broadcast») ----------

    @Test
    fun `context_created local добавляет в список, ставит active и appliedSkills`() = runBlocking {
        val c = ctx("c-new").copy(skills = listOf("sk1"))
        store.onWsMessage(ServerMsg.ContextCreatedMsg(c, ServerMsg.ContextCreatedOrigin.LOCAL))
        assertEquals("c-new", store.contexts.value.first().id)
        assertEquals("c-new", store.activeCtxId.value)
        assertEquals(listOf("sk1"), store.appliedSkills.value)
    }

    @Test
    fun `context_created без origin трактуется как local (back-compat)`() = runBlocking {
        store.onWsMessage(ServerMsg.ContextCreatedMsg(ctx("c-legacy")))
        assertEquals("c-legacy", store.activeCtxId.value)
    }

    @Test
    fun `context_created remote только prepend без перехвата экрана и с дедупом`() = runBlocking {
        // Активный контекст уже есть — REMOTE-событие не должно его смещать.
        store.onWsMessage(loadedContext(ctx("c-active")))
        store.onWsMessage(
            ServerMsg.ContextCreatedMsg(ctx("c-remote").copy(skills = listOf("skX")), ServerMsg.ContextCreatedOrigin.REMOTE)
        )
        assertEquals("c-active", store.activeCtxId.value)
        assertTrue(store.contexts.value.any { it.id == "c-remote" })
        // appliedSkills создателя не трогаем (у c-active их нет → пусто).
        assertTrue(store.appliedSkills.value.isEmpty())
        // Эхо/гонки: повторное событие не плодит дубль.
        store.onWsMessage(
            ServerMsg.ContextCreatedMsg(ctx("c-remote"), ServerMsg.ContextCreatedOrigin.REMOTE)
        )
        assertEquals(1, store.contexts.value.count { it.id == "c-remote" })
    }

    // ---------- contexts: автозагрузка свежего чата ----------

    @Test
    fun `contexts загружает самый свежий чат при активном null`() = runBlocking {
        store.onWsMessage(
            ServerMsg.ContextsMsg(listOf(ctx("c1", 100), ctx("c2", 300), ctx("c3", null)))
        )
        val load = sender.sent.filterIsInstance<CliMsg.LoadContext>().single()
        assertEquals("c2", load.ctxId)
        assertEquals(3, store.contexts.value.size)
    }

    @Test
    fun `contexts не грузит, если все lastMessageAt пустые или 0`() = runBlocking {
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(ctx("c1", null), ctx("c2", 0))))
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun `contexts не автогружает при уже активном контексте`() = runBlocking {
        val c = ctx("c1", 500)
        store.onWsMessage(loadedContext(c))
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(c)))
        assertTrue(sender.sent.isEmpty())
        assertEquals("c1", store.activeCtxId.value)
    }

    @Test
    fun `contexts инициализирует plans-заглушки и recovery-счётчики`() = runBlocking {
        store.onWsMessage(
            ServerMsg.ContextsMsg(
                listOf(
                    ctx("c1", 10, activePlanId = "p1"),
                    ctx("c2", 10).copy(recoveryCount = 3),
                    ctx("c3")
                )
            )
        )
        // plans: заглушка только у контекста с activePlanId; отсутствие ключа — плана нет.
        assertEquals("Загрузка...", store.plans.value["c1"]?.title)
        assertNull(store.plans.value["c2"])
        assertTrue(!store.plans.value.containsKey("c3"))
        // recovery: счётчики из context.json (ноль/null пропускаются).
        assertEquals(3, store.recoveryCounts.value["c2"])
        assertNull(store.recoveryCounts.value["c1"])
    }

    // ---------- context_loaded ----------

    @Test
    fun `context_loaded заменяет сообщения, ставит activeCtx и appliedSkills`() = runBlocking {
        val c = ctx("c1").copy(skills = listOf("sk1"))
        val msgs = listOf(ChatMessage(ChatRole.USER, text = "q", ts = 1))
        store.onWsMessage(loadedContext(c, msgs))
        assertEquals("c1", store.activeCtxId.value)
        assertEquals(msgs, sink.replaced.last())
        assertEquals(listOf("sk1"), store.appliedSkills.value)
    }

    @Test
    fun `context_loaded без контекста сбрасывает appliedSkills`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c1").copy(skills = listOf("sk1"))))
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = null, messages = emptyList()))
        assertTrue(store.appliedSkills.value.isEmpty())
    }

    @Test
    fun `context_loaded с recoveryCount ставит счётчик`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c9").copy(recoveryCount = 2)))
        assertEquals(2, store.recoveryCounts.value["c9"])
    }

    // ---------- run-состояния ----------

    @Test
    fun `run_start-run_end-run_state-chain_waiting`() = runBlocking {
        store.onWsMessage(ServerMsg.ChainWaitingMsg("c1", "a2"))
        assertEquals(mapOf("c1" to "a2"), store.waitingAgents.value)

        store.onWsMessage(ServerMsg.RunStartMsg("c1", "a1"))
        assertEquals(mapOf("c1" to "a1"), store.runnings.value)
        // run_start убирает ctx из waiting (агент взял чат).
        assertTrue(store.waitingAgents.value.isEmpty())

        store.onWsMessage(ServerMsg.ChainWaitingMsg("c2", "a3"))
        store.onWsMessage(ServerMsg.RunStateMsg(listOf(soft.eac.agentsclient.data.model.RunActive("c5", "a9"))))
        // run_state — полная замена активных сессий.
        assertEquals(mapOf("c5" to "a9"), store.runnings.value)

        store.onWsMessage(ServerMsg.RunEndMsg("c2", "a3"))
        assertTrue(store.waitingAgents.value.isEmpty())
    }

    // ---------- handoff ----------

    @Test
    fun `handoff_pending-cancelled только для активного контекста`() = runBlocking {
        val c = ctx("c1")
        store.onWsMessage(loadedContext(c))
        store.onWsMessage(ServerMsg.HandoffPendingMsg("c1", handoff()))
        assertEquals("a2", store.pendingHandoff.value?.to)

        store.onWsMessage(ServerMsg.HandoffPendingMsg("other", handoff("a5")))
        assertEquals("a2", store.pendingHandoff.value?.to) // чужой ctx игнорируется

        store.onWsMessage(ServerMsg.HandoffCancelledMsg("c1"))
        assertNull(store.pendingHandoff.value)
    }

    @Test
    fun `handoff патчит contexts и активный контекст`() = runBlocking {
        val c = ctx("c1")
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(c)))
        store.onWsMessage(loadedContext(c))
        store.onWsMessage(ServerMsg.HandoffMsg("c1", handoff()))
        assertEquals("a2", store.contexts.value[0].activeAgentId)
        assertEquals(1, store.contexts.value[0].handoffs.size)
        assertEquals("a2", store.activeCtx.value?.activeAgentId)
        // подтверждённый handoff сбрасывает pending
        assertNull(store.pendingHandoff.value)
    }

    @Test
    fun `handoff для неактивного контекста патчит только список`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c1")))
        store.onWsMessage(ServerMsg.HandoffMsg("c2", handoff()))
        // c2 в списке нет — патч no-op по filter-логике map; activeCtx не тронут
        assertEquals("a1", store.activeCtx.value?.activeAgentId)
    }

    // ---------- skills_applied ----------

    @Test
    fun `skills_applied принимается только для активного контекста`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c1"), listOf(ChatMessage(ChatRole.USER, text = "q", ts = 1))))
        store.onWsMessage(ServerMsg.SkillsAppliedMsg("c2", listOf("x")))
        assertTrue(store.appliedSkills.value.isEmpty())
        store.onWsMessage(ServerMsg.SkillsAppliedMsg("c1", listOf("x", "y")))
        assertEquals(listOf("x", "y"), store.appliedSkills.value)
    }

    // ---------- message: system-роль обновляет activeAgentId ----------

    @Test
    fun `message системной роли обновляет activeAgentId активного контекста`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c1")))
        val sys = ChatMessage(ChatRole.SYSTEM, agentId = "a7", text = "route", ts = 1)
        store.onWsMessage(ServerMsg.MessageMsg("c1", sys))
        assertEquals("a7", store.activeCtx.value?.activeAgentId)
        // И стример получил событие (фейк записал).
        assertEquals(1, sink.events.size)
    }

    // ---------- error / notifications / receipts ----------

    @Test
    fun `error уходит в flow errors`() = runBlocking {
        val got = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { store.errors.collect { got += it } }
        store.onWsMessage(ServerMsg.ErrorMsg("boom"))
        awaitUntil { got.isNotEmpty() }
        assertEquals(listOf("boom"), got)
        job.cancel()
    }

    @Test
    fun `agent_notification только для активного контекста и sticky прокидывается`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c1")))
        val got = mutableListOf<AppNotification>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { store.notifications.collect { got += it } }

        store.onWsMessage(ServerMsg.AgentNotificationMsg("other", "чужое", sticky = true))
        store.onWsMessage(ServerMsg.AgentNotificationMsg("c1", "своё", sticky = true))
        awaitUntil { got.isNotEmpty() }
        assertEquals(listOf(AppNotification("своё", sticky = true)), got)
        job.cancel()
    }

    @Test
    fun `message_received эмитит receipt`() = runBlocking {
        var receipts = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) { store.messageReceipts.collect { receipts++ } }
        store.onWsMessage(ServerMsg.MessageReceivedMsg("c1"))
        awaitUntil { receipts >= 1 }
        assertEquals(1, receipts)
        job.cancel()
    }

    // ---------- archive_status ----------

    @Test
    fun `archive_status пишет статусы и sticky-тосты`() = runBlocking {
        store.onWsMessage(loadedContext(ctx("c1")))
        // Загружаем список контекстов, чтобы contextName резолвил имя для тоста архива.
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(ctx("c1"))))
        val got = mutableListOf<AppNotification>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { store.notifications.collect { got += it } }

        store.onWsMessage(ServerMsg.ArchiveStatusMsg("c1", soft.eac.agentsclient.data.model.ArchiveState.PREPARING))
        assertEquals(soft.eac.agentsclient.data.model.ArchiveState.PREPARING, store.archiveStatuses.value["c1"]?.state)

        store.onWsMessage(ServerMsg.ArchiveStatusMsg("c1", soft.eac.agentsclient.data.model.ArchiveState.READY, url = "http://u/a.zip"))
        awaitUntil { got.isNotEmpty() }
        assertTrue(got.last().sticky)
        assertTrue(got.last().text.contains("Ctx-c1"))

        store.onWsMessage(ServerMsg.ArchiveStatusMsg("c2", soft.eac.agentsclient.data.model.ArchiveState.ERROR, error = "нет файлов"))
        awaitUntil { got.size >= 2 }
        assertTrue(got.last().text.contains("нет файлов"))
        job.cancel()
    }

    // ---------- onReconnect / no-op типы ----------

    @Test
    fun `onReconnect перезагружает активный контекст`() = runBlocking {
        store.onReconnect()
        assertTrue(sender.sent.isEmpty()) // без активного контекста — тихо
        store.onWsMessage(loadedContext(ctx("c7")))
        store.onReconnect()
        val load = sender.sent.last() as CliMsg.LoadContext
        assertEquals("c7", load.ctxId)
    }

    @Test
    fun `no-op типы не роняют диспетчер и не мутируют состояние`() = runBlocking {
        // queued / ask_user / system_notice / image / agent_wait_cancelled
        store.onWsMessage(ServerMsg.QueuedMsg("c1", 1))
        store.onWsMessage(ServerMsg.AskUserMsg("c1", "a1", "вопрос?"))
        store.onWsMessage(ServerMsg.SystemNoticeMsg("text"))
        store.onWsMessage(ServerMsg.ImageMsg("c1", "f.png", "url"))
        store.onWsMessage(ServerMsg.AgentWaitCancelledMsg("c1", "a1"))
        assertTrue(store.contexts.value.isEmpty())
        assertNull(store.activeCtxId.value)
    }

    // ---------- training_session_reopened (WP-6.1) ----------

    @Test
    fun `training_session_reopened эмитит sessionId в flow и не трогает контексты`() = runBlocking {
        val got = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { store.trainingReopened.collect { got += it } }

        // Контекст-чат загружен; reopened-событие не должно его менять (веб-семантика:
        // LearningPage.tsx делает только loadSessions — перезагрузку списка сессий обучения).
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(ctx("c1"))))
        store.onWsMessage(loadedContext(ctx("c1")))
        store.onWsMessage(ServerMsg.TrainingSessionReopenedMsg("s1"))
        awaitUntil { got.isNotEmpty() }
        assertEquals(listOf("s1"), got)
        assertEquals(listOf("c1"), store.contexts.value.map { it.id })
        assertEquals("c1", store.activeCtxId.value)
        job.cancel()
    }

    private suspend fun awaitUntil(cond: () -> Boolean) {
        val ok = withTimeoutOrNull(3_000) {
            while (!cond()) delay(10)
            true
        }
        assertTrue("Состояние не наступило за отведённое время", ok == true)
    }

    // ---------- Фейки ----------

    private class FakeSender : WsSender {
        val sent = mutableListOf<CliMsg>()
        override fun send(msg: CliMsg): SendOutcome {
            sent += msg
            return SendOutcome(delivered = true)
        }
    }

    private class FakeSink : MessageSink {
        val replaced = mutableListOf<List<ChatMessage>>()
        val events = mutableListOf<ServerMsg>()
        private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
        override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
        override fun handleStreamEvent(msg: ServerMsg) {
            events += msg
        }

        override fun replaceMessages(list: List<ChatMessage>) {
            replaced += list
            _messages.value = list
        }
    }
}
