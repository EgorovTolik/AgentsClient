package soft.eac.agentsclient.data.net

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Тесты скачивания файлов сервера по ссылкам чата (фича владельца 19 дек):
 * filenameFromServerFileUrl / percentDecode (чистая логика) + RestClient.downloadFile
 * на MockWebServer (X-Token, 401-retry, !ok → ApiError, hard-cap лимита,
 * origin-guard X-Token — N8-F1).
 */
class ServerFileDownloadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        // Origin-guard читает статический AuthTokenHolder — всегда оставляем «нет конфигурации».
        AuthTokenHolder.serverOrigin = null
        AuthTokenHolder.token = ""
    }

    // ---------- filenameFromServerFileUrl ----------

    @Test
    fun `имя — basename из path-query, percent-decoded`() {
        assertEquals(
            "poem.txt",
            filenameFromServerFileUrl("http://h/api/files?ctx=c1&path=poem.txt"),
        )
        assertEquals(
            "my notes.md",
            filenameFromServerFileUrl("http://h/api/files?ctx=c1&path=my%20notes.md"),
        )
        assertEquals(
            "x.png",
            filenameFromServerFileUrl("http://h/api/files?ctx=c1&path=attachments%2Fx.png"),
        )
    }

    @Test
    fun `пустой или мусорный path — file`() {
        assertEquals("file", filenameFromServerFileUrl("http://h/api/files"))
        assertEquals("file", filenameFromServerFileUrl("http://h/api/files?ctx=c1"))
        assertEquals("file", filenameFromServerFileUrl("http://h/api/files?path="))
        assertEquals("file", filenameFromServerFileUrl("http://h/api/files?path=%2F%2F"))
    }

    @Test
    fun `path-traversal в имени съедается basename и sanitize`(): Unit {
        // После decode путь "a/../secret.txt" → basename "secret.txt";
        // служебные сегменты и '/' в имя не попадают (cache-safe).
        assertEquals(
            "secret.txt",
            filenameFromServerFileUrl("http://h/api/files?path=a%2F..%2Fsecret.txt"),
        )
    }

    @Test
    fun `plus в query остаётся символом имени, не пробелом`() {
        assertEquals(
            "a+b.log",
            filenameFromServerFileUrl("http://h/api/files?path=a+b.log"),
        )
    }

    // ---------- percentDecode ----------

    @Test
    fun `percentDecode — ascii, utf-8 и некорректные последовательности`() {
        assertEquals("plain", percentDecode("plain"))
        assertEquals("a b", percentDecode("a%20b"))
        assertEquals("привет.txt", percentDecode("%D0%BF%D1%80%D0%B8%D0%B2%D0%B5%D1%82.txt"))
        // Срезанный %XX (не hex) остаётся литералом.
        assertEquals("100%zz", percentDecode("100%zz"))
        assertEquals("%", percentDecode("%"))
    }

    // ---------- RestClient.downloadFile ----------

    private fun client(
        token: String?,
        onUnauthorized: (() -> Unit)? = null,
        limitBytes: Long = SERVER_FILE_MAX_DOWNLOAD_BYTES,
    ) = RestClient(
        baseUrlProvider = { server.url("/").toString() },
        tokenProvider = { token },
        onUnauthorized = onUnauthorized,
        ok = defaultOkHttp(),
        downloadLimitBytes = limitBytes,
    )

    @Test
    fun `скачивание — байты, X-Token и имя файла из ссылки`() = runBlocking {
        val bytes = ByteArray(300) { (it % 251).toByte() }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))

        val result = client("secret-token")
            .downloadFile("${server.url("/")}/api/files?ctx=c1&path=my%20file.txt")

        assertArrayEquals(bytes, result.bytes)
        assertEquals("my file.txt", result.filename)
        assertEquals("secret-token", server.takeRequest().getHeader("X-Token"))
    }

    @Test
    fun `404 отдаёт ApiError с телом ошибки`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(404).setBody("""{"message":"not found"}""")
        )
        try {
            client(null).downloadFile("${server.url("/")}/api/files?ctx=c1&path=missing.txt")
            fail("ожидался ApiError")
        } catch (e: ApiError) {
            assertEquals(404, e.status)
            assertTrue(e.body!!.contains("not found"))
        }
    }

    @Test
    fun `401 вызывает onUnauthorized и повторяет один раз`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"unauthorized"}"""))
        server.enqueue(MockResponse().setBody(okio.Buffer().write("data".toByteArray())))

        val invalidations = AtomicInteger()
        val result = client("stale", onUnauthorized = { invalidations.incrementAndGet() })
            .downloadFile("${server.url("/")}/api/files?ctx=c1&path=a.txt")

        assertEquals(1, invalidations.get())
        assertEquals("a.txt", result.filename)
        assertEquals("data", String(result.bytes))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `превышение лимита — FileTooLargeException с русским сообщением`() = runBlocking {
        // Лимит 16 байт; тело 64 байта — потоковое чтение должно оборваться на cap.
        server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(64) { 7 })))
        try {
            client(null, limitBytes = 16)
                .downloadFile("${server.url("/")}/api/files?ctx=c1&path=big.bin")
            fail("ожидался FileTooLargeException")
        } catch (e: FileTooLargeException) {
            assertTrue(e.message!!.contains("Файл слишком большой"))
        }
    }

    @Test
    fun `maxBytes-параметр — малый лимит TEXT-превью бросает FileTooLargeException`() = runBlocking {
        // R13 L-1/G-T1: отдельный cap TEXT-превью — конструкторный лимит не трогаем,
        // вызывающий передаёт maxBytes; тело 32 байта при лимите 16 байт превышает его.
        server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(32) { 9 })))
        try {
            client(null)
                .downloadFile(
                    "${server.url("/")}/api/files?ctx=c1&path=app.log",
                    maxBytes = 16,
                )
            fail("ожидался FileTooLargeException")
        } catch (e: FileTooLargeException) {
            assertTrue(e.message!!.contains("Файл слишком большой"))
            assertTrue(e.message!!.contains(">16 байт"))
        }
    }

    @Test
    fun `maxBytes-параметр — ровно лимит — успех`() = runBlocking {
        val bytes = ByteArray(16) { 5 }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
        val result = client(null)
            .downloadFile("${server.url("/")}/api/files?ctx=c1&path=edge.log", maxBytes = 16)
        assertArrayEquals(bytes, result.bytes)
    }

    @Test
    fun `origin-guard — serverOrigin сконфигурирован и URL чужой → ApiError без запроса`() = runBlocking {
        with(HttpUrl.Companion) { AuthTokenHolder.serverOrigin = "http://elsewhere.example".toHttpUrl() }
        server.enqueue(MockResponse().setBody(okio.Buffer().write("data".toByteArray())))

        try {
            client("secret-token").downloadFile("${server.url("/")}/api/files?ctx=c1&path=a.txt")
            fail("ожидался ApiError")
        } catch (e: ApiError) {
            assertEquals(0, e.status)
            assertTrue(e.message!!.contains("чужого хоста"))
        }
        // Запрос не должен дойти до сервера вовсе.
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `origin-guard — serverOrigin совпадает с сервером → скачивание работает`() = runBlocking {
        AuthTokenHolder.serverOrigin = server.url("/")
        server.enqueue(MockResponse().setBody(okio.Buffer().write("data".toByteArray())))

        val result = client("tok").downloadFile("${server.url("/")}/api/files?ctx=c1&path=a.txt")

        assertEquals("data", String(result.bytes))
        assertEquals("a.txt", result.filename)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `ровно лимит байтов — успех (boundary)`() = runBlocking {
        val bytes = ByteArray(16) { 3 }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
        val result = client(null, limitBytes = 16)
            .downloadFile("${server.url("/")}/api/files?ctx=c1&path=edge.bin")
        assertArrayEquals(bytes, result.bytes)
    }

    // ---------- RestClient.downloadToFile (стриминг OTHER на диск, задача 19 дек про OOM) ----------

    @Test
    fun `downloadToFile — контент на диске совпадает с серверным, размер верен`() = runBlocking {
        // Крупный бинарный «apk»-подобный контент: путь на диск идёт потоково, без кучи.
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
        val target = File(tmp.root, "out/app-debug.apk")

        val size = client("secret-token")
            .downloadToFile("${server.url("/")}/api/files?ctx=c1&path=app-debug.apk", target)

        assertEquals(bytes.size.toLong(), size)
        assertArrayEquals(bytes, target.readBytes())
        // Перезапись (rwt): повторная загрузка не накапливает хвост.
        server.enqueue(MockResponse().setBody(okio.Buffer().write("x".toByteArray())))
        val size2 = client(null).downloadToFile("${server.url("/")}/api/files?ctx=c1&path=app-debug.apk", target)
        assertEquals(1L, size2)
        assertEquals("x", target.readText())
    }

    @Test
    fun `downloadToFile — превышение капа - FileTooLargeException и частичный файл удалён`() = runBlocking {
        // Лимит 16 байт; тело 100 КБ — потоковая копия должна оборваться на cap
        // (проверка ДО записи: даже пустой целевой файл удаляется в catch) и убрать
        // частичный файл с диска, иначе «Повторить» открыл бы недокачанный хвост.
        server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(100_000) { 7 })))
        val target = File(tmp.root, "out/big.bin")

        try {
            client(null, limitBytes = 16).downloadToFile(
                "${server.url("/")}/api/files?ctx=c1&path=big.bin", target,
            )
            fail("ожидался FileTooLargeException")
        } catch (e: FileTooLargeException) {
            assertTrue(e.message!!.contains("Файл слишком большой"))
        }
        assertFalse(target.exists())
    }

    @Test
    fun `downloadToFile — X-Token подставляется в заголовке`() = runBlocking {
        server.enqueue(MockResponse().setBody(okio.Buffer().write("data".toByteArray())))
        val target = File(tmp.root, "a.txt")

        client("secret-token").downloadToFile("${server.url("/")}/api/files?ctx=c1&path=a.txt", target)

        assertEquals("secret-token", server.takeRequest().getHeader("X-Token"))
        assertEquals("data", target.readText())
    }

    @Test
    fun `downloadToFile !ok — ApiError и файл не создаётся`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"not found"}"""))
        val target = File(tmp.root, "missing.bin")

        try {
            client(null).downloadToFile("${server.url("/")}/api/files?ctx=c1&path=missing.bin", target)
            fail("ожидался ApiError")
        } catch (e: ApiError) {
            assertEquals(404, e.status)
        }
        assertFalse(target.exists())
    }
}
