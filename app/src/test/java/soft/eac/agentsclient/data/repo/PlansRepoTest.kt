package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.StepStatus
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient

/**
 * Тесты PlansRepo: заглушки, загрузка active-plan, optimistic-патч статуса шага с откатом
 * (App.tsx handlePlanStepStatus / WP-R2d). REST — через MockWebServer.
 */
class PlansRepoTest {

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var errors: MutableList<String>
    private lateinit var repo: PlansRepo

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        scope = CoroutineScope(Dispatchers.Unconfined)
        errors = mutableListOf()
        val api = MultiagentsApi(
            RestClient(baseUrlProvider = { server.url("/").toString() }, tokenProvider = { null })
        )
        repo = PlansRepo(api, scope, onError = { errors += it })
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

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

    private suspend fun awaitUntil(cond: () -> Boolean) {
        val ok = withTimeoutOrNull(3_000) {
            while (!cond()) delay(10)
            true
        }
        assertTrue("Состояние не наступило за отведённое время", ok == true)
    }

    private fun ctx(id: String, planId: String? = null) = ContextMeta(
        id = id, name = "Ctx-$id", createdAt = 0, activeAgentId = "a1", activePlanId = planId
    )

    @Test
    fun `initFromContexts ставит заглушки только для контекстов с активным планом`() {
        repo.initFromContexts(listOf(ctx("c1", "p1"), ctx("c2")))
        assertEquals("Загрузка...", repo.plans.value["c1"]?.title)
        assertNull(repo.plans.value["c2"])
    }

    @Test
    fun `loadForContext грузит план вместо заглушки`() = runBlocking {
        server.enqueue(MockResponse().setBody(planJson))
        repo.loadForContext("c1", "p1")
        assertEquals("Загрузка...", repo.plans.value["c1"]?.title) // синхронная заглушка
        awaitUntil { repo.plans.value["c1"]?.title == "План" }
        assertEquals("p1", repo.plans.value["c1"]?.id)
        val path = server.takeRequest().path ?: ""
        assertTrue(path.startsWith("/api/contexts/c1/active-plan"))
    }

    @Test
    fun `reload resetFirst ставит null до ответа`() = runBlocking {
        server.enqueue(MockResponse().setBody(planJson))
        repo.loadForContext("c1", "p1")
        awaitUntil { repo.plans.value["c1"]?.title == "План" }

        server.enqueue(MockResponse().setBody(planJson)) // ответ для повторной загрузки
        repo.reload("c1", resetFirst = true)
        assertNull(repo.plans.value["c1"]) // reset до асинхронного ответа
        awaitUntil { repo.plans.value["c1"]?.title == "План" }
    }

    @Test
    fun `clear удаляет ключ`() {
        repo.initFromContexts(listOf(ctx("c1", "p1")))
        repo.clear("c1")
        assertTrue(!repo.plans.value.containsKey("c1"))
    }

    @Test
    fun `patchSteps меняет шаги существующего плана и no-op без плана`() {
        repo.initFromContexts(listOf(ctx("c1", "p1")))
        val stub = repo.plans.value["c1"]!!
        repo.patchSteps("c1", stub.steps + soft.eac.agentsclient.data.model.PlanStep(
            id = "x", task = "новый", status = StepStatus.PENDING
        ))
        assertEquals(1, repo.plans.value["c1"]?.steps?.size)
        // Без плана — no-op, ключ не появляется.
        repo.patchSteps("nope", emptyList())
        assertTrue(!repo.plans.value.containsKey("nope"))
    }

    @Test
    fun `setStepStatusOptimistic патчит и шлёт REST`() = runBlocking {
        server.enqueue(MockResponse().setBody(planJson))
        repo.loadForContext("c1", "p1")
        awaitUntil { repo.plans.value["c1"]?.title == "План" }

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        repo.setStepStatusOptimistic("c1", "s1", StepStatus.IN_PROGRESS)
        awaitUntil { PlanUtils.stepStatusAt(repo.plans.value["c1"]?.steps, "s1") == StepStatus.IN_PROGRESS }

        val req = server.takeRequest() // loadForContext
        val post = server.takeRequest() // setStepStatus
        assertEquals("POST", post.method)
        assertTrue(post.path!!.contains("/api/contexts/c1/plans/p1/steps/s1/status"))
        assertTrue(post.body.readUtf8().contains("\"in_progress\""))
    }

    @Test
    fun `setStepStatusOptimistic откатывает при ошибке сервера`() = runBlocking {
        server.enqueue(MockResponse().setBody(planJson))
        repo.loadForContext("c1", "p1")
        awaitUntil { repo.plans.value["c1"]?.title == "План" }

        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"message":"упс"}"""))
        repo.setStepStatusOptimistic("c1", "s1", StepStatus.DONE)
        awaitUntil { errors.isNotEmpty() }

        // Откат против ТЕКУЩЕГО дерева: статус снова pending.
        assertEquals(StepStatus.PENDING, PlanUtils.stepStatusAt(repo.plans.value["c1"]?.steps, "s1"))
        assertTrue(errors.single().startsWith("Не удалось обновить статус шага"))
    }

    @Test
    fun `setStepStatusOptimistic — совпадающий статус no-op`() = runBlocking {
        server.enqueue(MockResponse().setBody(planJson))
        repo.loadForContext("c1", "p1")
        awaitUntil { repo.plans.value["c1"]?.title == "План" }

        repo.setStepStatusOptimistic("c1", "s2a", StepStatus.DONE) // уже done
        val count = server.requestCount
        assertEquals(1, count) // только GET active-plan, POST не было
    }

    @Test
    fun `ошибка загрузки плана уходит в onError`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"нет"}"""))
        repo.loadForContext("c1", "p1")
        awaitUntil { errors.isNotEmpty() }
        assertTrue(errors.single().startsWith("Не удалось загрузить активный план c1"))
    }
}
