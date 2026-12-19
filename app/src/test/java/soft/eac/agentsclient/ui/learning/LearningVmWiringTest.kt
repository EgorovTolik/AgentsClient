package soft.eac.agentsclient.ui.learning

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.repo.AppStateStore
import soft.eac.agentsclient.data.repo.SendOutcome
import soft.eac.agentsclient.data.repo.WsSender
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.WsClientPort
import soft.eac.agentsclient.domain.WsConnState

/**
 * Wiring-тест learning-портов AppViewModel (WP-6.1): вход/выход детального экрана
 * (load_context сессии ↔ восстановление предыдущего контекста) и проброс
 * training_session_reopened. Фикстуры — как в AppViewModelTest (фейковый порт, Unconfined).
 */
class LearningVmWiringTest {

    private lateinit var scope: CoroutineScope
    private lateinit var port: FakePort
    private lateinit var store: AppStateStore
    private lateinit var vm: AppViewModel

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        port = FakePort()
        // REST никуда не ведёт: learning-CRUD здесь не вызывается.
        val api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        store = AppStateStore(api, WsSender { msg -> port.send(msg); SendOutcome(delivered = true) }, scope)
        vm = AppViewModel(store, port, api, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun ctx(id: String) = ContextMeta(id = id, name = "Ctx-$id", createdAt = 0, activeAgentId = "a1")

    // ---------- open/close learning session ----------

    @Test
    fun `openLearningSession грузит контекст сессии и запоминает предыдущий активный`() {
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx("c1"), messages = emptyList()))

        vm.openLearningSession("s1")

        assertEquals(
            listOf(CliMsg.LoadContext("s1")),
            port.sent.filterIsInstance<CliMsg.LoadContext>(),
        )
        // Активный контекст стора станет «s1» только после context_loaded от сервера.
        assertEquals("c1", store.activeCtxId.value)
    }

    @Test
    fun `closeLearningSession восстанавливает запомненный контекст и идемпотентна`() {
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx("c1"), messages = emptyList()))
        vm.openLearningSession("s1")
        port.sent.clear()

        vm.closeLearningSession()
        vm.closeLearningSession() // повторный выход — no-op (запоминание сброшено)

        assertEquals(
            listOf(CliMsg.LoadContext("c1")),
            port.sent.filterIsInstance<CliMsg.LoadContext>(),
        )
    }

    @Test
    fun `closeLearningSession без входа — no-op`() {
        vm.closeLearningSession()
        assertTrue(port.sent.isEmpty())
    }

    @Test
    fun `openLearningSession при активе уже равном сессии не запоминает prev`() {
        // Сервер сам прислал context_loaded обучающей сессии (например, ресинк), затем вход:
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx("s1"), messages = emptyList()))
        vm.openLearningSession("s1")
        vm.closeLearningSession()
        // Восстанавливать нечего — prev не был запомнен; единственные load_context — на «s1».
        assertTrue(port.sent.filterIsInstance<CliMsg.LoadContext>().all { it.ctxId == "s1" })
    }

    // ---------- trainingReopened проброс ----------

    @Test
    fun `trainingReopened пробрасывает sessionId из стора`() = runBlocking {
        val got = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { vm.trainingReopened.collect { got += it } }
        store.onWsMessage(ServerMsg.TrainingSessionReopenedMsg("s9"))
        // РазбуфериSharedFlow доставляет через диспетчер — ждём доставку (как в AppStateStoreTest).
        val ok = withTimeoutOrNull(3_000) {
            while (got.isEmpty()) kotlinx.coroutines.delay(10)
            true
        }
        assertTrue("reopened не доставлен за отведённое время", ok == true)
        assertEquals(listOf("s9"), got)
        job.cancel()
    }

    // ---------- Фейки ----------

    private class FakePort : WsClientPort {
        val sent = mutableListOf<CliMsg>()
        private val _connection = kotlinx.coroutines.flow.MutableStateFlow(WsConnState.CONNECTED)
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
