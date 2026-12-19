package soft.eac.agentsclient.ui.mistakes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.MistakesSession
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.repo.AppStateStore
import soft.eac.agentsclient.data.repo.SendOutcome
import soft.eac.agentsclient.data.repo.WsSender
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.WsClientPort
import soft.eac.agentsclient.domain.WsConnState
import soft.eac.agentsclient.domain.mistakesDedupKey

/**
 * Тесты WP-6.2 «Работа над ошибками»: чистые хелперы [MistakesUtils] (ключ дедупа,
 * мапперы истории/фильтр WS-событий по ctxId сессии, имя/статус сессии) и in-flight
 * дедуп AppViewModel.ensureMistakesSession (два параллельных входа = один fetch —
 * фейковый fetcher с задержкой считает вызовы).
 */
class MistakesSessionUtilsTest {

    // ---------- Ключ дедупа ----------

    @Test
    fun `ключ дедупа нормализует пробелы и различает контексты`() {
        assertEquals(mistakesDedupKey("ctx-1"), mistakesDedupKey("  ctx-1 "))
        assertNotEquals(mistakesDedupKey("ctx-1"), mistakesDedupKey("ctx-2"))
        assertTrue(mistakesDedupKey("ctx-1").contains("ctx-1"))
    }

    // ---------- Имя/статус сессии (контракт 200/201 → found) ----------

    private fun session(name: String = "Разбор: задача X", found: Boolean) =
        MistakesSession(id = "s1", name = name, analyzedCtxId = "c1", activeAgentId = FLOW_MANAGER_AGENT_ID, found = found)

    @Test
    fun `статус сессии — восстановлена при found=true (HTTP 200), создана при false (HTTP 201)`() {
        assertEquals("Сессия восстановлена", mistakesSessionStatusLabel(found = true))
        assertEquals("Сессия создана", mistakesSessionStatusLabel(found = false))
    }

    @Test
    fun `имя сессии берётся из ответа, пустое — дефолтный заголовок`() {
        assertEquals("Разбор: задача X", mistakesSessionTitle(session(name = "Разбор: задача X", found = true)))
        assertEquals(MISTAKES_DEFAULT_TITLE, mistakesSessionTitle(session(name = "   ", found = false)))
        assertEquals(MISTAKES_DEFAULT_TITLE, mistakesSessionTitle(null))
    }

    // ---------- Фильтр WS-событий по ctxId сессии ----------

    @Test
    fun `serverMsgCtxId достаёт ctxId значимых событий и null для прочих`() {
        assertEquals("s1", serverMsgCtxId(ServerMsg.DeltaMsg("s1", "flow-manager", 7, "текст")))
        assertEquals("s1", serverMsgCtxId(ServerMsg.MessageReceivedMsg("s1")))
        assertEquals("s1", serverMsgCtxId(ServerMsg.RunStartMsg("s1", "flow-manager")))
        // События без ctxId и вне фильтра экрана → null.
        assertNull(serverMsgCtxId(ServerMsg.ErrorMsg(message = "boom")))
        assertNull(serverMsgCtxId(ServerMsg.AgentsMsg(agents = emptyList())))
        assertNull(serverMsgCtxId(ServerMsg.TrainingSessionReopenedMsg("t1")))
    }

    @Test
    fun `isMistakesStreamEvent фильтрует стрим-события только по ctxId сессии`() {
        val events = listOf(
            ServerMsg.MessageMsg("s1", msg(role = ChatRole.ASSISTANT, text = "привет")),
            ServerMsg.MessageStartMsg("s1", "flow-manager", 3),
            ServerMsg.DeltaMsg("s1", "flow-manager", 3, " chunk"),
            ServerMsg.ThinkingDeltaMsg("s1", "flow-manager", 3, " hum"),
            ServerMsg.AssistantEndMsg("s1", "flow-manager", 3, "итог"),
        )
        for (e in events) {
            assertTrue("stream-событие должно проходить: $e", isMistakesStreamEvent(e, "s1"))
            assertFalse("чужой ctxId не проходит: $e", isMistakesStreamEvent(e, "other"))
        }
        // Не-стрим типы — всегда false.
        assertFalse(isMistakesStreamEvent(ServerMsg.RunStartMsg("s1", "flow-manager"), "s1"))
    }

    // ---------- Мапперы истории ----------

    private fun rawMsg(role: ChatRole, agentId: String?, text: String, ts: Long = 0) =
        ChatMessage(role = role, agentId = agentId, text = text, ts = ts)

    @Test
    fun `mapAnalyzedMessages отсекает flow-manager и проставляет id с ts-фолбэком`() {
        val raw = listOf(
            rawMsg(ChatRole.USER, null, "вопрос", ts = 100),
            rawMsg(ChatRole.ASSISTANT, "flow-manager", "служебное"),
            rawMsg(ChatRole.ASSISTANT, "worker", "ответ"),
            rawMsg(ChatRole.SYSTEM, null, "system-note"),
        )
        val mapped = mapAnalyzedMessages(raw) { 777 }
        // flow-manager исключён; порядок сохранён.
        assertEquals(listOf("вопрос", "ответ", "system-note"), mapped.map { it.text })
        // Нумерация id — сквозная по оставшимся (индекс после фильтра).
        assertEquals(listOf("msg-1", "msg-2", "msg-3"), mapped.map { it.id })
        // ts-фолбэк: 0/отрицательные заменяются часами, валидный сохраняется.
        assertEquals(100L, mapped[0].ts)
        assertEquals(777L, mapped[1].ts)
        assertEquals(777L, mapped[2].ts)
    }

    @Test
    fun `mapSessionMessages keeps все сообщения сессии включая flow-manager`() {
        val raw = listOf(
            rawMsg(ChatRole.USER, null, "вопрос", ts = 5),
            rawMsg(ChatRole.ASSISTANT, FLOW_MANAGER_AGENT_ID, "анализ", ts = 6),
        )
        val mapped = mapSessionMessages(raw) { 999 }
        assertEquals(listOf("вопрос", "анализ"), mapped.map { it.text })
        assertEquals(listOf("msg-1", "msg-2"), mapped.map { it.id })
        assertEquals(listOf(5L, 6L), mapped.map { it.ts })
    }

    private fun msg(role: ChatRole, text: String) =
        ChatMessage(role = role, agentId = "flow-manager", text = text, ts = 1)

    // ---------- VM: in-flight дедуп ensureMistakesSession ----------

    private lateinit var scope: CoroutineScope
    private lateinit var port: FakePort
    private lateinit var store: AppStateStore
    private lateinit var vm: AppViewModel
    private var fetchCalls = 0

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        port = FakePort()
        // REST никуда не ведёт: fetch сессии подменяется счётчиком в каждом тесте.
        val api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        store = AppStateStore(
            api = api,
            wsSender = WsSender { msg -> port.send(msg); SendOutcome(delivered = true) },
            scope = scope,
        )
        vm = AppViewModel(store, port, api, scope, mistakesSessionFetch = { id ->
            fetchCalls += 1
            delay(FETCH_DELAY_MS)
            session(name = "Сессия $id", found = fetchCalls % 2 == 0)
        })
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `два параллельных входа на один ctxId дают ОДИН fetch (in-flight дедуп)`() = runBlocking {
        val a = scope.async { vm.ensureMistakesSession("ctx-1") }
        val b = scope.async { vm.ensureMistakesSession("  ctx-1  ") } // тот же ключ после trim
        val ra = a.await()
        val rb = b.await()

        assertEquals(1, fetchCalls)
        assertTrue(ra.isSuccess)
        assertEquals(rb.getOrNull(), ra.getOrNull())
        assertEquals("Сессия ctx-1", ra.getOrNull()?.name)
    }

    @Test
    fun `разные ctxId — разные сессии, дедуп только внутри ключа`() = runBlocking {
        val a = scope.async { vm.ensureMistakesSession("ctx-A") }
        val b = scope.async { vm.ensureMistakesSession("ctx-B") }
        a.await(); b.await()
        assertEquals(2, fetchCalls)
    }

    @Test
    fun `после завершения дедуп-запись чистится — повторный вход снова fetчит`() = runBlocking {
        vm.ensureMistakesSession("ctx-1")
        assertEquals(1, fetchCalls)
        vm.ensureMistakesSession("ctx-1")
        assertEquals(2, fetchCalls)
    }

    @Test
    fun `ошибка fetch прокидывается как Result failure и следующий вызов повторяет`() = runBlocking {
        val failing = AppViewModel(
            store = AppStateStore(
                api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null })),
                wsSender = WsSender { port.send(it); SendOutcome(delivered = true) },
                scope = scope,
            ),
            ws = port,
            api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null })),
            injectedScope = scope,
            // Именованно (не trailing-lambda): последним параметром конструктора теперь
            // credentialsSink — mistakesSessionFetch больше не «последний».
            mistakesSessionFetch = { throw IllegalStateException("404 контекст не найден") },
        )

        val first = failing.ensureMistakesSession("c-x")
        assertTrue(first.isFailure)
        // Сессия «та же» VM не создаётся после ошибки — повторный ensure кинет снова.
        assertTrue(failing.ensureMistakesSession("c-x").isFailure)
    }

    // ---------- VM: отправка/abort явным ctxId сессии ----------

    @Test
    fun `sendMistakesMessage шлёт message на ctxId сессии независимо от активного контекста`() {
        // Активный контекст стора — другой (главный чат), отправка всё равно идёт на sid.
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ContextMeta("main", "Главный", 0, "a1"), messages = emptyList()))
        port.sent.clear()

        val result = vm.sendMistakesMessage("sid-9", "  привет анализ  ")

        assertEquals(true, result?.delivered)
        val sent = port.sent.filterIsInstance<CliMsg.Message>()
        assertEquals(1, sent.size)
        assertEquals("sid-9", sent[0].ctxId)
        assertEquals("привет анализ", sent[0].text)
    }

    @Test
    fun `sendMistakesMessage на пустой ввод без вложений — no-op null`() {
        assertNull(vm.sendMistakesMessage("sid-9", "   "))
        assertTrue(port.sent.filterIsInstance<CliMsg.Message>().isEmpty())
    }

    @Test
    fun `abortMistakesRun шлёт abort на ctxId сессии`() {
        vm.abortMistakesRun("sid-9")
        assertEquals(listOf(CliMsg.Abort("sid-9")), port.sent.filterIsInstance<CliMsg.Abort>())
    }

    // ---------- Фейки/константы ----------

    companion object {
        private const val FETCH_DELAY_MS = 250L
    }

    private class FakePort : WsClientPort {
        val sent = mutableListOf<CliMsg>()
        private val _connection = MutableStateFlow(WsConnState.CONNECTED)
        override val connection: StateFlow<WsConnState> = _connection.asStateFlow()
        private val _incoming = MutableSharedFlow<ServerMsg>(extraBufferCapacity = 16)
        override val incoming: SharedFlow<ServerMsg> = _incoming
        private val _reconnectEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
        override val reconnectEvents: SharedFlow<Unit> = _reconnectEvents

        override fun send(msg: CliMsg): soft.eac.agentsclient.domain.WsSendResult {
            sent += msg
            return soft.eac.agentsclient.domain.WsSendResult(delivered = true)
        }
    }
}
