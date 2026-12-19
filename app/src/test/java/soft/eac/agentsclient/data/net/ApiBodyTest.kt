package soft.eac.agentsclient.data.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ToolGroup
import soft.eac.agentsclient.data.model.ToolNameRef

/**
 * Тесты тела PUT /api/agents/:id через updateAgentRaw (WP-4.1, MockWebServer как RestClientTest):
 * JsonObject-патч уходит «как есть», включая явные JsonNull (Known issue #1 — encode() их срезает).
 */
class ApiBodyTest {

    private lateinit var server: MockWebServer
    private lateinit var api: MultiagentsApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = MultiagentsApi(
            RestClient({ server.url("/").toString() }, { null }, ok = defaultOkHttp())
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `updateAgentRaw отправляет тело 1-в-1 включая явный null`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val patch = buildJsonObject {
            put("name", JsonPrimitive("Новое имя"))
            put("model", JsonNull) // явный сброс model
            put("thinkingLevel", JsonNull)
            put("disabledTools", JsonArray(listOf(JsonPrimitive("bash"), JsonPrimitive("write"))))
        }

        api.updateAgentRaw("agent/1 id", patch)

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        // id экранирован: enc() = URLEncoder + замена '+' на '%20'
        assertEquals("/api/agents/agent%2F1%20id", request.path)

        val sent = Json.parseToJsonElement(request.body.readUtf8()) as JsonObject
        assertEquals(patch.keys, sent.keys)
        assertEquals(JsonNull, sent["model"])
        assertEquals(JsonNull, sent["thinkingLevel"])
        assertEquals(JsonPrimitive("Новое имя"), sent["name"])
        assertEquals(2, (sent["disabledTools"] as JsonArray).size)
    }

    @Test
    fun `пустой патч отправляется как пустой объект`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        api.updateAgentRaw("a1", JsonObject(emptyMap()))
        val request = server.takeRequest()
        assertEquals("{}", request.body.readUtf8())
    }

    @Test
    fun `updateAgentRaw не режет вложенные null (в отличие от encode)`() {
        // Known issue #1 регрессия: тело updateAgentRaw не проходит pruneNulls.
        val patch = buildJsonObject {
            put("nested", buildJsonObject { put("model", JsonNull) })
        }
        runBlocking {
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            api.updateAgentRaw("a1", patch)
            val sent = Json.parseToJsonElement(
                server.takeRequest().body.readUtf8()
            ) as JsonObject
            val nested = sent["nested"] as JsonObject
            assertTrue(nested.containsKey("model"))
            assertEquals(JsonNull, nested["model"])
        }
    }

    @Test
    fun `tools парсит серверный контракт групп id-title-tools`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"groups":[{"id":"builtin","title":"Встроенные pi","fetchedAt":null},
               {"id":"mcp","title":"MCP","tools":[{"name":"mcp__jira","description":"Jira"}]}],
               "fetchedAt":1700000000000}"""
        ))
        val resp = api.tools()
        assertEquals(listOf("builtin", "mcp"), resp.groups.map { it.id })
        assertEquals("Встроенные pi", resp.groups[0].title)
        assertEquals(emptyList<ToolNameRef>(), resp.groups[0].tools)
        assertEquals("Jira", resp.groups[1].tools[0].description)
        assertNotNull(resp.fetchedAt)
        // smoke: конструктор модели совпадает с контрактом (compile-time)
        ToolGroup("x", "X", listOf(ToolNameRef("read")))

        Unit // runBlocking-выражение должно возвращать Unit (требование JUnit, как RestClientTest)
    }

    @Test
    fun `refreshTools декодирует свежие группы из POST-ответа`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"groups":[{"id":"other","title":"Прочее","tools":[]}],"fetchedAt":2}"""
        ))
        val resp = api.refreshTools()
        assertEquals("Прочее", resp.groups[0].title)
        assertEquals(2L, resp.fetchedAt)
    }
}
