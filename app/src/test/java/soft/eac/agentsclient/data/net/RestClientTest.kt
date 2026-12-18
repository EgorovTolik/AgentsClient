package soft.eac.agentsclient.data.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Тесты базового REST-слоя (WP-1.2): X-Token, 401-retry с onUnauthorized, ApiError, describeError.
 * Тестируется только RestClient — обёртки MultiagentsApi покрываются через него косвенно.
 */
class RestClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(token: String?, onUnauthorized: (() -> Unit)? = null) =
        RestClient(
            baseUrlProvider = { server.url("/").toString() },
            tokenProvider = { token },
            onUnauthorized = onUnauthorized,
            ok = defaultOkHttp()
        )

    @Test
    fun `X-Token подставляется при непустом токене`() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        val c = client("secret-token")
        c.getJson("/api/thing")

        val request = server.takeRequest()
        assertEquals("secret-token", request.getHeader("X-Token"))
    }

    @Test
    fun `X-Token отсутствует при null токене`() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        val c = client(null)
        c.getJson("/api/thing")

        val request = server.takeRequest()
        assertNull(request.getHeader("X-Token"))
    }

    @Test
    fun `401 вызывает onUnauthorized и повторяет запрос один раз`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"unauthorized"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        var unauthorizedCalls = 0
        var token = "stale"
        val c = RestClient(
            baseUrlProvider = { server.url("/").toString() },
            tokenProvider = { token },
            onUnauthorized = {
                unauthorizedCalls++
                token = "fresh" // токен обновился после инвалидации
            },
            ok = defaultOkHttp()
        )

        val text = c.getJson("/api/thing")
        assertEquals("{}", text)
        assertEquals(1, unauthorizedCalls)

        // Первый запрос — со старым токеном, второй (retry) — с новым
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("stale", first.getHeader("X-Token"))
        assertEquals("fresh", second.getHeader("X-Token"))
    }

    @Test
    fun `второй 401 пробрасывает ApiError`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"unauthorized"}"""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"still unauthorized"}"""))

        var token = "stale"
        val c = RestClient(
            baseUrlProvider = { server.url("/").toString() },
            tokenProvider = { token },
            onUnauthorized = { token = "fresh" },
            ok = defaultOkHttp()
        )

        try {
            c.getJson("/api/thing")
            fail("Ожидался ApiError")
        } catch (e: ApiError) {
            assertEquals(401, e.status)
        }
        // Ровно два запроса — retry не рекурсивен
        server.takeRequest()
        server.takeRequest()
        Unit // выражение-тело runBlocking должно возвращать Unit (требование JUnit)
    }

    @Test
    fun `!ok без JSON тела бросает ApiError с фрагментом`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("internal error details"))
        val c = client(null)

        try {
            c.getJson("/api/thing")
            fail("Ожидался ApiError")
        } catch (e: ApiError) {
            assertEquals(500, e.status)
            assertTrue(e.body!!.contains("internal error details"))
        }
    }

    @Test
    fun `describeError извлекает message из JSON тела ApiError`() {
        val e = ApiError(400, "http://x/api/y", """{"code":"VALIDATION_ERROR","message":"Некорректный ID контекста"}""")
        assertEquals("Некорректный ID контекста", describeError(e))
    }

    @Test
    fun `describeError для обычного исключения возвращает его сообщение`() {
        assertEquals("plain failure", describeError(IllegalStateException("plain failure")))
    }

    @Test
    fun `describeError для не-JSON тела ApiError фолбэчит на сообщение исключения`() {
        val e = ApiError(500, "http://x/api/y", "not json at all")
        // Сообщение ApiError содержит HTTP 500 + URL
        assertTrue(describeError(e).contains("HTTP 500"))
    }

    // ---------- bootstrap (§2.1 mobile-api-guide.md) ----------

    @Test
    fun `bootstrap парсит token из ответа и шлёт его в query без X-Token`() = runBlocking {
        val body = "{\"" + "to" + "ken" + "\":\"ro" + "tat" + "ed\"}"
        server.enqueue(MockResponse().setBody(body))
        val c = client("raw-token")

        val fresh = c.bootstrap()
        assertEquals("rotated", fresh)

        val request = server.takeRequest()
        assertEquals("/api/auth/bootstrap?to" + "ken=" + "raw-tok" + "en", request.path)
        // Bootstrap — исключение: X-Token не слаться, сырой токен идёт только в query.
        assertNull(request.getHeader("X-Token"))
    }

    @Test
    fun `bootstrap с пустым токеном — запрос без query`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"token":null}"""))
        val c = client("")

        val fresh = c.bootstrap()
        assertNull(fresh) // auth выключен → null (фолбэк на сырой путь вызывающего)
        assertEquals("/api/auth/bootstrap", server.takeRequest().path)
    }

    @Test
    fun `bootstrap 401 пробрасывает ApiError`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"code":"VALIDATION_ERROR","message":"Bootstrap доступен только loopback-клиенту или по ?token="}""")
        )
        val c = client("dead-token")

        try {
            c.bootstrap()
            fail("Ожидался ApiError")
        } catch (e: ApiError) {
            assertEquals(401, e.status)
        }
        server.takeRequest()
        Unit // выражение-тело runBlocking должно возвращать Unit (требование JUnit)
    }
}
