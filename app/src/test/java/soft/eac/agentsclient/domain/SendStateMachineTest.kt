package soft.eac.agentsclient.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

/**
 * Машина состояний композера AppViewModel (web ChatCore.tsx useChatSend + InputArea):
 * SENT_PENDING/watchdog/receipt/evictedOlder/offline + truncateHistory. Watchdog-таймер
 * — инъектируемый [watchdogWait]-гейт через Channel (виртуальный «clock» без реальных delay;
 * coroutines-test в зависимостях нет, gradle-файлы вне зоны задачи).
 */
class SendStateMachineTest {

    private lateinit var scope: CoroutineScope
    private lateinit var port: FakePort
    private lateinit var store: AppStateStore
    private lateinit var gate: Channel<Unit>
    private lateinit var notices: MutableList<String>
    private lateinit var vm: AppViewModel

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        port = FakePort()
        val api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))
        store = AppStateStore(api, WsSender { msg -> port.send(msg); SendOutcome(delivered = true) }, scope)
        gate = Channel(Channel.UNLIMITED)
        notices = mutableListOf()
        vm = AppViewModel(
            store = store,
            ws = port,
            api = api,
            injectedScope = scope,
            watchdogWait = { gate.receive() },
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private val ctx = ContextMeta(id = "c1", name = "Ctx", createdAt = 0, activeAgentId = "a1")

    private suspend fun awaitUntil(predicate: () -> Boolean): Boolean =
        withTimeoutOrNull(2_000) { while (!predicate()) delay(10) } != null

    private fun activateContext() {
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx, messages = emptyList()))
    }

    /** Собрать тосты VM в список (Unconfined — синхронно с tryEmit). */
    private fun collectNotices() {
        scope.launch { vm.notices.collect { notices += it } }
    }

    // ---------- sendText → SENT_PENDING + CliMsg.Message ----------

    @Test
    fun `sendText ставит SENT_PENDING и отправляет Message`() {
        activateContext()
        val ok = vm.sendText("привет")
        assertTrue(ok)
        assertEquals(SentState.SENT_PENDING, vm.sentState.value)
        val msg = port.sent.filterIsInstance<CliMsg.Message>().single()
        assertEquals("c1", msg.ctxId)
        assertEquals("привет", msg.text)
        assertNull(msg.files)
    }

    @Test
    fun `sendText маппит вложения в WsFile filename+content base64`() {
        activateContext()
        val att = Attachment(
            filename = "shot.png",
            base64Content = "aGVsbG8=",
            sizeBytes = 5,
            isImage = true,
            mimeType = "image/png",
        )
        vm.sendText("", listOf(att))
        val msg = port.sent.filterIsInstance<CliMsg.Message>().single()
        // Веб: файл без текста → «Посмотри на файл».
        assertEquals(AppViewModel.FILE_ONLY_TEXT, msg.text)
        assertEquals(1, msg.files?.size)
        assertEquals("shot.png", msg.files?.single()?.filename)
        assertEquals("aGVsbG8=", msg.files?.single()?.content)
    }

    @Test
    fun `sendText no-op при пустом тексте и пустых вложениях или без контекста`() {
        vm.sendText("   ")
        assertTrue(port.sent.isEmpty())
        activateContext()
        assertFalse(vm.sendText(""))
        assertTrue(port.sent.isEmpty())
    }

    // ---------- receipt → IDLE ----------

    @Test
    fun `message_received сбрасывает SENT_PENDING в IDLE`() = runBlocking {
        activateContext()
        vm.sendText("привет")
        store.onWsMessage(ServerMsg.MessageReceivedMsg(ctxId = "c1"))
        assertTrue(awaitUntil { vm.sentState.value == SentState.IDLE })
    }

    // ---------- watchdog ----------

    @Test
    fun `watchdog по таймауту даёт тост и разблокирует композер`() = runBlocking {
        collectNotices()
        activateContext()
        vm.sendText("привет")
        gate.send(Unit) // «прошли 15 секунд» без message_received
        assertTrue(awaitUntil { vm.sentState.value == SentState.IDLE })
        assertTrue(notices.contains(AppViewModel.NOTICE_WATCHDOG))
    }

    @Test
    fun `receipt до таймаута гасит watchdog — тоста нет`() = runBlocking {
        collectNotices()
        activateContext()
        vm.sendText("привет")
        store.onWsMessage(ServerMsg.MessageReceivedMsg(ctxId = "c1"))
        assertTrue(awaitUntil { vm.sentState.value == SentState.IDLE })
        gate.send(Unit) // поздний тик таймера — job уже отменён
        delay(50)
        assertEquals(SentState.IDLE, vm.sentState.value)
        assertTrue(notices.isEmpty())
    }

    @Test
    fun `новая отправка перезапускает watchdog — старый тост не приходит`() = runBlocking {
        collectNotices()
        activateContext()
        vm.sendText("первое")
        gate.trySend(Unit) // тик по ПЕРВОМУ ожиданию
        assertTrue(awaitUntil { vm.sentState.value == SentState.IDLE })
        assertTrue(notices.contains(AppViewModel.NOTICE_WATCHDOG))
        notices.clear()
        vm.sendText("второе") // новый watchdog-жид в гейте
        gate.send(Unit)
        assertTrue(awaitUntil { notices.contains(AppViewModel.NOTICE_WATCHDOG) })
    }

    // ---------- SendResult: evictedOlder / offline ----------

    @Test
    fun `evictedOlder разблокирует мгновенно и тостит про переполнение`() = runBlocking {
        collectNotices()
        port.result = FakePort.Result(delivered = false, evictedOlder = true)
        activateContext()
        vm.sendText("привет")
        assertTrue(awaitUntil { vm.sentState.value == SentState.IDLE })
        assertTrue(notices.contains(AppViewModel.NOTICE_OUTBOX_EVICTED))
        // Watchdog не armed: поздний тик гейта ничего не меняет.
        gate.trySend(Unit)
        delay(50)
        assertEquals(SentState.IDLE, vm.sentState.value)
    }

    @Test
    fun `offline — SENT_PENDING плюс тост об очереди`() = runBlocking {
        collectNotices()
        port.result = FakePort.Result(delivered = false, evictedOlder = false)
        activateContext()
        vm.sendText("привет")
        assertEquals(SentState.SENT_PENDING, vm.sentState.value)
        assertTrue(awaitUntil { notices.contains(AppViewModel.NOTICE_OFFLINE_QUEUED) })
    }

    // ---------- truncateHistory ----------

    @Test
    fun `truncateHistory отправляет TruncateHistory с fromIndex активного контекста`() {
        activateContext()
        vm.truncateHistory(fromIndex = 3)
        val t = port.sent.filterIsInstance<CliMsg.TruncateHistory>().single()
        assertEquals("c1", t.ctxId)
        assertEquals(3, t.fromIndex)
    }

    @Test
    fun `truncateHistory без активного контекста ничего не шлёт`() {
        vm.truncateHistory(fromIndex = 0)
        assertTrue(port.sent.isEmpty())
    }

    // ---------- фейковый порт (настраиваемый SendResult) ----------

    private class FakePort : WsClientPort {
        data class Result(val delivered: Boolean, val evictedOlder: Boolean)

        val sent = mutableListOf<CliMsg>()
        var result = Result(delivered = true, evictedOlder = false)

        private val _incoming = MutableSharedFlow<ServerMsg>(extraBufferCapacity = 64)
        override val incoming: SharedFlow<ServerMsg> = _incoming.asSharedFlow()

        private val _reconnectEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
        override val reconnectEvents: SharedFlow<Unit> = _reconnectEvents.asSharedFlow()

        private val _connection = MutableStateFlow(WsConnState.CONNECTED)
        override val connection: StateFlow<WsConnState> = _connection.asStateFlow()

        override fun send(msg: CliMsg): WsSendResult {
            sent += msg
            return WsSendResult(delivered = result.delivered, evictedOlder = result.evictedOlder)
        }
    }
}
