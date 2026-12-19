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
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.model.StepStatus
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.repo.AppStateStore
import soft.eac.agentsclient.data.repo.PlanUtils
import soft.eac.agentsclient.data.repo.SendOutcome
import soft.eac.agentsclient.data.repo.WsSender

/**
 * WP-3.1: VM-прокидка планов (AppViewModel.activePlan/setStepStatus → PlansRepo через стор).
 * REST — MockWebServer; скоуп Unconfined (REST уходит в Dispatchers.IO — ожидания через awaitUntil).
 */
class PlansWiringTest {

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var port: FakePort
    private lateinit var store: AppStateStore
    private lateinit var vm: AppViewModel
    private val notifications = mutableListOf<AppNotificationHolder>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        scope = CoroutineScope(Dispatchers.Unconfined)
        port = FakePort()
        val api = MultiagentsApi(
            RestClient(baseUrlProvider = { server.url("/").toString() }, tokenProvider = { null })
        )
        store = AppStateStore(api, WsSender { msg -> port.send(msg); SendOutcome(delivered = true) }, scope)
        vm = AppViewModel(store, port, api, scope)
        scope.launch { store.notifications.collect { notifications += AppNotificationHolder(it.text, it.sticky) } }
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    /** Дерево плана: s1 pending, s2 in_progress с подшагом s2a done → total=3, done=1. */
    private val planJson = """
        {"plan":{
          "id":"p1","title":"План","createdBy":"u","createdAt":0,"status":"executing",
          "steps":[
            {"id":"s1","task":"шаг 1","status":"pending"},
            {"id":"s2","task":"шаг 2","status":"in_progress",
             "steps":[{"id":"s2a","task":"подшаг","status":"done"}]}
          ]
        }}
    """.trimIndent()

    private fun ctx(planId: String?) = ContextMeta(
        id = "c1", name = "Ctx", createdAt = 0, activeAgentId = "a1", activePlanId = planId
    )

    private suspend fun awaitUntil(cond: () -> Boolean) {
        val ok = withTimeoutOrNull(3_000) {
            while (!cond()) delay(10)
            true
        }
        assertTrue("Состояние не наступило за отведённое время", ok == true)
    }

    /** Загрузить активный контекст c1 с планом p1 (context_loaded → loadForContext → GET active-plan). */
    private fun loadActiveContextWithPlan() {
        server.enqueue(MockResponse().setBody(planJson))
        store.onWsMessage(ServerMsg.ContextLoadedMsg(context = ctx("p1"), messages = emptyList()))
    }

    @Test
    fun `activePlan возвращает план активного контекста и null без него`() = runBlocking {
        assertNull(vm.activePlan())
        loadActiveContextWithPlan()
        awaitUntil { vm.activePlan()?.title == "План" }
        assertEquals("p1", vm.activePlan()?.id)
    }

    @Test
    fun `setStepStatus патчит дерево через PlansRepo и отправляет REST`() = runBlocking {
        loadActiveContextWithPlan()
        awaitUntil { vm.activePlan()?.title == "План" }

        val before = PlanUtils.planProgressOf(vm.activePlan())
        assertNotNull(before)
        assertEquals(3, before!!.total)
        assertEquals(1, before.done)

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        vm.setStepStatus("s2", StepStatus.DONE)

        // Оптимистичный патч виден сразу; REST-вызов ушёл.
        awaitUntil { PlanUtils.planProgressOf(vm.activePlan())?.done == 2 }
        val req: RecordedRequest = awaitRequest { it.path?.endsWith("/steps/s2/status") == true }
        assertEquals("POST", req.method)
        assertTrue(req.path!!.contains("/api/contexts/c1/plans/p1/steps/s2/status"))
        assertTrue(String(req.body.readUtf8().toByteArray()).contains("\"done\""))
    }

    @Test
    fun `ошибка REST откатывает статус шага и поднимает sticky-уведомление`() = runBlocking {
        loadActiveContextWithPlan()
        awaitUntil { vm.activePlan()?.title == "План" }

        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"message":"boom"}"""))
        vm.setStepStatus("s2", StepStatus.DONE)

        awaitUntil { notifications.any { it.text.startsWith("Не удалось обновить статус шага") } }
        awaitUntil { PlanUtils.stepStatusAt(vm.activePlan()?.steps, "s2") == StepStatus.IN_PROGRESS }
        // Откат — прогресс вернулся к «до» (done=1 из total=3), уведомление sticky.
        val progress = PlanUtils.planProgressOf(vm.activePlan())
        assertEquals(1, progress?.done)
        assertEquals(3, progress?.total)
        assertTrue(notifications.last().sticky)
    }

    @Test
    fun `setStepStatus без активного контекста no-op`() = runBlocking {
        vm.setStepStatus("s1", StepStatus.DONE)
        assertTrue(store.plans.value.isEmpty())
    }

    // ---------- хелперы ----------

    private suspend fun awaitRequest(pred: (RecordedRequest) -> Boolean): RecordedRequest {
        var req: RecordedRequest? = null
        withTimeoutOrNull(3_000) {
            while (req == null || !pred(req!!)) {
                req = server.takeRequest()
            }
        }
        val found = requireNotNull(req) { "REST-запрос не зафиксирован" }
        return found
    }

    /** Снимок уведомления для проверок в тестах (store.AppNotification — repo-тип). */
    private data class AppNotificationHolder(val text: String, val sticky: Boolean)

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
