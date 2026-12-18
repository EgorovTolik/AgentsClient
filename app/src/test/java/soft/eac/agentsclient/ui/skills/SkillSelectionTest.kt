package soft.eac.agentsclient.ui.skills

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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.repo.AppStateStore
import soft.eac.agentsclient.data.repo.SendOutcome
import soft.eac.agentsclient.data.repo.WsSender
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.SentState
import soft.eac.agentsclient.domain.WsClientPort
import soft.eac.agentsclient.domain.WsConnState
import soft.eac.agentsclient.domain.WsSendResult

/**
 * Тесты выбора навыков (WP-4.2): apply_skills шлётся по кнопке «Применить» внутри пикера;
 * отправка сообщения НЕ скрывает apply — выбор живёт в [SkillPicker] и сбрасывается после apply.
 */
class SkillSelectionTest {

    private lateinit var scope: CoroutineScope
    private lateinit var port: FakePort
    private lateinit var store: AppStateStore
    private lateinit var vm: AppViewModel

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        port = FakePort()
        val api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        store = AppStateStore(api, WsSender { msg -> port.send(msg); SendOutcome(delivered = true) }, scope)
        vm = AppViewModel(store, port, api, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private val ctx = ContextMeta(id = "c1", name = "Ctx", createdAt = 0, activeAgentId = "a1")

    private fun activateContext() {
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx, messages = emptyList()))
    }

    // ---------- SkillSelection (чистая логика) ----------

    @Test
    fun `toggle добавляет и снимает id`() {
        val selection = SkillSelection()
        assertTrue(selection.current.isEmpty())
        selection.toggle("s1")
        selection.toggle("s2")
        assertEquals(setOf("s1", "s2"), selection.current)
        selection.toggle("s1")
        assertEquals(setOf("s2"), selection.current)
    }

    @Test
    fun `remove снимает один id и clear очищает выбор`() {
        val selection = SkillSelection(setOf("s1", "s2", "s3"))
        selection.remove("s2")
        assertEquals(setOf("s1", "s3"), selection.current)
        selection.clear()
        assertTrue(selection.current.isEmpty())
    }

    // ---------- VM: applySkills (кнопка «Применить» в пикере) ----------

    @Test
    fun `applySkills шлёт ApplySkills с activeCtxId и ids`() {
        activateContext()
        val result = vm.applySkills(listOf("s1", "s2"))
        assertTrue(result)
        val msg = port.sent.filterIsInstance<CliMsg.ApplySkills>().single()
        assertEquals("c1", msg.ctxId)
        assertEquals(listOf("s1", "s2"), msg.skills)
    }

    @Test
    fun `applySkills без активного контекста ничего не шлёт`() {
        val result = vm.applySkills(listOf("s1"))
        assertFalse(result)
        assertTrue(port.sent.isEmpty())
    }

    @Test
    fun `пустой выбор - отдельного send нет`() {
        activateContext()
        val result = vm.applySkills(emptyList())
        assertFalse(result)
        assertTrue(port.sent.isEmpty())
    }

    // ---------- Новая семантика: отправка сообщения НЕ применяет навыки ----------

    @Test
    fun `отправка сообщения не шлёт ApplySkills`() {
        activateContext()
        val ok = vm.sendText("привет", emptyList())
        assertTrue(ok)
        assertEquals(1, port.sent.size)
        val msg = port.sent[0] as CliMsg.Message
        assertEquals("c1", msg.ctxId)
        assertEquals("привет", msg.text)
    }

    @Test
    fun `reset после apply - выбор очищается при нажатии Применить`() {
        activateContext()
        val selection = SkillSelection(setOf("s1", "s2"))
        vm.applySkills(selection.current.toList())
        selection.clear()
        assertTrue(selection.current.isEmpty())
        assertEquals(1, port.sent.size)
        assertTrue(port.sent[0] is CliMsg.ApplySkills)
    }

    @Test
    fun `отправка сообщения после apply не дублирует ApplySkills`() {
        activateContext()
        val selection = SkillSelection(setOf("s1"))
        vm.applySkills(selection.current.toList())
        selection.clear()
        val ok = vm.sendText("привет", emptyList())
        assertTrue(ok)
        assertEquals(2, port.sent.size)
        assertTrue(port.sent[0] is CliMsg.ApplySkills)
        assertTrue(port.sent[1] is CliMsg.Message)
    }

    @Test
    fun `при отправке сообщения sentState подтверждается как в sendText`() = runBlocking {
        activateContext()
        val ok = vm.sendText("привет", emptyList())
        assertTrue(ok)
        assertEquals(SentState.SENT_PENDING, vm.sentState.value)
        store.onWsMessage(ServerMsg.MessageReceivedMsg(ctxId = "c1"))
        // подтверждение пришло — состояние сбрасывается (как в AppViewModelTest)
        kotlinx.coroutines.withTimeoutOrNull(2_000) {
            while (vm.sentState.value != SentState.IDLE) delay(10)
        }
        assertEquals(SentState.IDLE, vm.sentState.value)
    }

    // ---------- фейковый порт ----------

    private class FakePort : WsClientPort {
        val sent = mutableListOf<CliMsg>()

        private val _incoming = MutableSharedFlow<ServerMsg>(extraBufferCapacity = 64)
        override val incoming: SharedFlow<ServerMsg> = _incoming.asSharedFlow()

        private val _reconnectEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
        override val reconnectEvents: SharedFlow<Unit> = _reconnectEvents.asSharedFlow()

        private val _connection = MutableStateFlow(WsConnState.CONNECTED)
        override val connection: StateFlow<WsConnState> = _connection.asStateFlow()

        override fun send(msg: CliMsg): WsSendResult {
            sent += msg
            return WsSendResult(delivered = true, evictedOlder = false)
        }
    }
}
