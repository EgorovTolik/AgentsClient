package soft.eac.agentsclient.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.repo.AppStateStore
import soft.eac.agentsclient.data.repo.SendOutcome
import soft.eac.agentsclient.data.repo.WsSender

/**
 * Тесты AppViewModel-фасада: фейковый WsClientPort записывает исходящие CliMsg;
 * REST не дёргается (refreshContextSizes в этих тестах не вызывается). Скоуп — Unconfined,
 * чтобы подписки VM (incoming/reconnects/receipts) работали синхронно с runBlocking.
 */
class AppViewModelTest {

    private lateinit var scope: CoroutineScope
    private lateinit var port: FakePort
    private lateinit var store: AppStateStore
    private lateinit var vm: AppViewModel
    private lateinit var api: MultiagentsApi

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        port = FakePort()
        // REST-порт никуда не ведёт; contextMessages/contextSizes здесь не используются.
        api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        store = AppStateStore(api, WsSender { msg -> port.send(msg); SendOutcome(delivered = true) }, scope)
        vm = AppViewModel(store, port, api, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    // ---------- sidebar-действия (WP-2.5) ----------

    @Test
    fun `createChat отправляет create_context`() {
        vm.createChat()
        assertEquals(1, port.sent.filterIsInstance<CliMsg.CreateContext>().size)
    }

    @Test
    fun `renameContext отправляет rename_context с тримом`() {
        vm.renameContext("c1", "  Новое имя  ")
        val msg = port.sent.filterIsInstance<CliMsg.RenameContext>().single()
        assertEquals("c1", msg.ctxId)
        assertEquals("Новое имя", msg.name)
    }

    @Test
    fun `renameContext с пустым именем no-op`() {
        vm.renameContext("c1", "   ")
        assertTrue(port.sent.filterIsInstance<CliMsg.RenameContext>().isEmpty())
    }

    @Test
    fun `deleteContext отправляет delete_context`() {
        vm.deleteContext("c1")
        assertEquals("c1", port.sent.filterIsInstance<CliMsg.DeleteContext>().single().ctxId)
    }

    @Test
    fun `prepareArchive отправляет prepare_archive`() {
        vm.prepareArchive("c1")
        assertEquals("c1", port.sent.filterIsInstance<CliMsg.PrepareArchive>().single().ctxId)
    }

    // ---------- фикстуры и хелперы ----------

    private val ctx = ContextMeta(id = "c1", name = "Ctx", createdAt = 0, activeAgentId = "a1")

    /** Дождаться условия (Unconfined-коллекторы + SharedFlow требуют хотя бы одного yield). */
    private suspend fun awaitUntil(predicate: () -> Boolean): Boolean =
        withTimeoutOrNull(2_000) { while (!predicate()) delay(10) } != null

    private fun activateContext() {
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx, messages = emptyList()))
    }

    // ---------- selectContext ----------

    @Test
    fun `selectContext отправляет load_context`() {
        vm.selectContext("c1")
        val load = port.sent.filterIsInstance<CliMsg.LoadContext>().single()
        assertEquals("c1", load.ctxId)
    }

    // ---------- sendText ----------

    @Test
    fun `sendText отправляет message с текстом и активным ctxId`() = runBlocking {
        activateContext()
        vm.sendText("привет")
        val msg = port.sent.filterIsInstance<CliMsg.Message>().single()
        assertEquals("c1", msg.ctxId)
        assertEquals("привет", msg.text)
    }

    @Test
    fun `sendText не отправляет пустой текст и текст без активного контекста`() {
        vm.sendText("   ")
        assertTrue(port.sent.isEmpty())
        activateContext()
        vm.sendText("ok") // валидный — для контраста
        assertEquals(1, port.sent.size)
    }

    @Test
    fun `sentState SENT_PENDING до message_received и IDLE после`() = runBlocking {
        activateContext()
        vm.sendText("привет")
        assertEquals(SentState.SENT_PENDING, vm.sentState.value)
        store.onWsMessage(ServerMsg.MessageReceivedMsg(ctxId = "c1"))
        assertTrue(awaitUntil { vm.sentState.value == SentState.IDLE })
    }

    // ---------- abortCurrentRun ----------

    @Test
    fun `abortCurrentRun отправляет abort с активным ctxId`() {
        activateContext()
        vm.abortCurrentRun()
        val abort = port.sent.filterIsInstance<CliMsg.Abort>().single()
        assertEquals("c1", abort.ctxId)
    }

    @Test
    fun `abortCurrentRun без активного контекста ничего не шлёт`() {
        vm.abortCurrentRun()
        assertTrue(port.sent.isEmpty())
    }

    // ---------- Баннер handoff с окном удержания (фидбек 19 дек №7) ----------

    private val testHandoff = Handoff(from = "a1", to = "a2", reason = "тест", ts = 0)

    private fun vmWithShortWindow(minVisibleMs: Long): AppViewModel =
        AppViewModel(store, port, api, scope, handoffBannerMinVisibleMs = minVisibleMs)

    @Test
    fun `handoff-баннер держится минимальное время после серверного сброса`() = runBlocking {
        activateContext()
        val vm2 = vmWithShortWindow(400L)
        store.onWsMessage(ServerMsg.HandoffPendingMsg(ctxId = "c1", handoff = testHandoff))
        assertEquals(testHandoff, vm2.handoffBanner.value)
        // Сервер снял pending почти сразу — баннер ещё виден (окно не истекло).
        store.onWsMessage(ServerMsg.HandoffCancelledMsg(ctxId = "c1"))
        delay(50)
        assertEquals(testHandoff, vm2.handoffBanner.value)
        // После истечения окна — скрыт.
        assertTrue(awaitUntil { vm2.handoffBanner.value == null })
    }

    @Test
    fun `отмена пользователем гасит handoff-баннер немедленно`() = runBlocking {
        activateContext()
        val vm2 = vmWithShortWindow(60_000L)
        store.onWsMessage(ServerMsg.HandoffPendingMsg(ctxId = "c1", handoff = testHandoff))
        vm2.cancelPendingHandoff()
        assertEquals("c1", port.sent.filterIsInstance<CliMsg.CancelHandoff>().single().ctxId)
        assertNull(vm2.handoffBanner.value)
    }

    @Test
    fun `смена контекста гасит handoff-баннер без ожидания окна`() = runBlocking {
        activateContext()
        val vm2 = vmWithShortWindow(60_000L)
        store.onWsMessage(ServerMsg.HandoffPendingMsg(ctxId = "c1", handoff = testHandoff))
        assertNotNull(vm2.handoffBanner.value)
        // Переключение на другой контекст — баннер принадлежит старому, скрыть сразу.
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx.copy(id = "c2"), messages = emptyList()))
        assertNull(vm2.handoffBanner.value)
    }

    // ---------- runnings через стор ----------

    @Test
    fun `run_start обновляет runnings, run_end очищает`() = runBlocking {
        store.onWsMessage(ServerMsg.RunStartMsg(ctxId = "c1", agentId = "a2"))
        assertEquals("a2", vm.runnings.value["c1"])
        store.onWsMessage(ServerMsg.RunEndMsg(ctxId = "c1", agentId = "a2"))
        assertNull(vm.runnings.value["c1"])
    }

    @Test
    fun `reconnect отправляет load_context активного контекста`() = runBlocking {
        activateContext()
        port.emitReconnect()
        assertTrue(awaitUntil { port.sent.any { it is CliMsg.LoadContext && it.ctxId == "c1" } })
    }

    // ---------- живое обновление кредов (creds-holder update) ----------

    @Test
    fun `updateCredentials делегирует значения в credentialsSink`() {
        val calls = mutableListOf<Pair<String, String>>()
        val localApi = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        val vm2 = AppViewModel(store, port, localApi, scope, credentialsSink = { url, token -> calls += url to token })
        vm2.updateCredentials("http://192.168.0.11:3000", "tok-1")
        vm2.updateCredentials("http://other:3000", "tok-2")
        assertEquals(listOf("http://192.168.0.11:3000" to "tok-1", "http://other:3000" to "tok-2"), calls)
    }

    @Test
    fun `updateCredentials по умолчанию no-op (без sink VM не падает)`() {
        // VM из setUp создан без credentialsSink — дефолтный no-op.
        vm.updateCredentials("http://x:3000", "t")
        assertTrue(port.sent.isEmpty())
    }

    // ---------- офлайн-тосты соединения (фидбек 19 дек) ----------

    @Test
    fun `DOWN-тост ровно один на офлайн-эпизод, UP при восстановлении`() = runBlocking {
        val port2 = FakePort(initial = WsConnState.CONNECTED)
        val vm2 = AppViewModel(store, port2, api, scope)
        val toasts = collectToasts(vm2)

        // Первый DISCONNECTED (после CONNECTED) — тост «вниз».
        port2.setConnection(WsConnState.DISCONNECTED)
        assertTrue(awaitUntil { toasts.contains(AppViewModel.NOTICE_SERVER_DOWN) })

        // Backoff-цикл: CONNECTING→DISCONNECTED ещё раз — повторного «вниз» нет (флаг).
        port2.setConnection(WsConnState.CONNECTING)
        port2.setConnection(WsConnState.DISCONNECTED)
        delay(50)
        assertEquals(1, toasts.count { it == AppViewModel.NOTICE_SERVER_DOWN })

        // CONNECTED — флаг сброшен + тост «вверх».
        port2.setConnection(WsConnState.CONNECTED)
        assertTrue(awaitUntil { toasts.contains(AppViewModel.NOTICE_SERVER_UP) })

        // Новый офлайн-эпизод — снова «вниз».
        port2.setConnection(WsConnState.DISCONNECTED)
        assertTrue(awaitUntil { toasts.count { it == AppViewModel.NOTICE_SERVER_DOWN } == 2 })
    }

    @Test
    fun `холодный старт офлайн (первый DISCONNECTED без CONNECTED) тоже показывает тост`() = runBlocking {
        // Продакшен-раскладка: WsClient стартует в CONNECTING, первая попытка падает → DISCONNECTED
        // (CONNECTED не было — тост всё равно показывается, см. onWsConnectionState).
        val port2 = FakePort(initial = WsConnState.CONNECTING)
        val vm2 = AppViewModel(store, port2, api, scope)
        val toasts = collectToasts(vm2)
        port2.setConnection(WsConnState.DISCONNECTED)
        assertTrue(awaitUntil { toasts.contains(AppViewModel.NOTICE_SERVER_DOWN) })
    }

    @Test
    fun `CONNECTED на старте не показывает UP без предшествующего DOWN`() = runBlocking {
        val port2 = FakePort(initial = WsConnState.CONNECTED)
        val vm2 = AppViewModel(store, port2, api, scope)
        val toasts = collectToasts(vm2)
        delay(50)
        assertTrue(toasts.isEmpty())
    }

    /**
     * Подписка на тосты VM до первых событий теста: SharedFlow(replay=0) без подписчика
     * молча дропает tryEmit; yield() регистрирует коллектора на event-loop'е runBlocking.
     */
    private suspend fun collectToasts(vm: AppViewModel): List<String> {
        val sink = mutableListOf<String>()
        // Unconfined-скоуп теста: коллектор регистрируется синхронно на лавн-е.
        scope.launch { vm.notices.collect { sink += it } }
        yield()
        return sink
    }

    // ---------- фейковый порт ----------

    private class FakePort(initial: WsConnState = WsConnState.CONNECTED) : WsClientPort {
        val sent = mutableListOf<CliMsg>()

        private val _incoming = MutableSharedFlow<ServerMsg>(extraBufferCapacity = 64)
        override val incoming: SharedFlow<ServerMsg> = _incoming.asSharedFlow()

        private val _reconnectEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
        override val reconnectEvents: SharedFlow<Unit> = _reconnectEvents.asSharedFlow()

        private val _connection = MutableStateFlow(initial)
        override val connection: StateFlow<WsConnState> = _connection.asStateFlow()

        fun setConnection(state: WsConnState) {
            _connection.value = state
        }

        override fun send(msg: CliMsg): WsSendResult {
            sent += msg
            return WsSendResult(delivered = true, evictedOlder = false)
        }

        fun emit(msg: ServerMsg) {
            _incoming.tryEmit(msg)
        }

        fun emitReconnect() {
            _reconnectEvents.tryEmit(Unit)
        }
    }
}