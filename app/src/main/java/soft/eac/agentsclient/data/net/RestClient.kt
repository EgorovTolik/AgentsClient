package soft.eac.agentsclient.data.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** HTTP-ошибка REST-ответа (web api.ts: ApiError — статус + URL + фрагмент тела). */
class ApiError(
    val status: Int,
    val url: String,
    val body: String? = null
) : Exception("HTTP $status $url${if (!body.isNullOrBlank()) ": ${body.take(200)}" else ""}") {
    override fun toString(): String = message ?: "ApiError($status)"
}

/** Человекочитаемое сообщение об ошибке API (web api.ts: describeError). */
fun describeError(e: Throwable): String {
    if (e is ApiError && !e.body.isNullOrBlank()) {
        try {
            val d = kotlinx.serialization.json.Json.parseToJsonElement(e.body)
            if (d is JsonObject) {
                val msg = (d["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (!msg.isNullOrBlank()) return msg
            }
        } catch (_: Exception) { /* тело не-JSON — ниже фолбэк */ }
    }
    return e.message ?: e.toString()
}

/** Дефолтный OkHttpClient: connect/read таймауты 10s (WP-1.2). */
internal fun defaultOkHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()

/** Read-таймаут скачивания файлов (фича владельца 19 дек): файлы крупнее превью — 60s. */
private const val FILE_DOWNLOAD_READ_TIMEOUT_SECONDS = 60L

/** Буфер потокового скачивания на диск ([downloadToFile]): 64 КБ в куче независимо от размера файла. */
private const val STREAM_COPY_BUFFER_BYTES = 64 * 1024

/**
 * Базовый REST-клиент для сервера multiagents (зеркало apiFetch из web/src/api.ts).
 *
 * - Заголовок X-Token подставляется только при непустом токене; Content-Type application/json для тел.
 * - При 401 вызывается [onUnauthorized] (хук инвалидации токена во WsClient/настройках) и запрос
 *   повторяется РОВНО ОДИН раз с новым токеном; второй 401 пробрасывается как ApiError.
 * - Тело ответа читается один раз; при !ok — ApiError(status, url, body).
 * - Все методы suspend + Dispatchers.IO.
 */
class RestClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String?,
    /** Хук инвалидации токена при первом 401 (вызывается ДО retry). Может быть null. */
    var onUnauthorized: (() -> Unit)? = null,
    private val ok: OkHttpClient = defaultOkHttp(),
    /**
     * Лимит байтов [downloadFile] (фича владельца 19 дек: файлы по ссылкам чата).
     * Параметр — для unit-тестов (малый лимит без гигантских буферов в памяти); в проде — константа.
     */
    internal val downloadLimitBytes: Long = SERVER_FILE_MAX_DOWNLOAD_BYTES,
) {
    private fun baseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    suspend fun getJson(path: String): String = execute("GET", path, null)

    suspend fun postJson(path: String, body: JsonElement?): String = execute("POST", path, body)

    suspend fun putJson(path: String, body: JsonElement?): String = execute("PUT", path, body)

    suspend fun deleteJson(path: String): String = execute("DELETE", path, null)

    /**
     * Bootstrap-handshake (§2.1 mobile-api-guide.md; server auth.ts createBootstrapHandler):
     * `GET /api/auth/bootstrap?token=<СЫРОЙ ТОКЕН>` — нативный клиент не loopback, поэтому
     * токен передаётся query-параметром (веб-эталон api.ts шлёт голый GET без токена —
     * его токен даётся по loopback-Origin; нам ?token= зеркалирует ручной handshake гайда).
     * X-Token заголовок НАМЕРЕННО не слаться: bootstrap — единственное /api-исключение.
     * Ответы сервера:
     * - 200 `{"token":"…"}` — свежий (возможно ротированный) токен;
     * - 200 `{"token":null}` — auth выключен / loopback без authToken → null (фолбэк на сырой);
     * - 401 (токен не совпал с config.json и клиент не loopback) и прочие !ok → ApiError.
     */
    suspend fun bootstrap(): String? = withContext(Dispatchers.IO) {
        val token = tokenProvider()?.trim().orEmpty()
        var url = baseUrl() + "/api/auth/bootstrap"
        if (token.isNotEmpty()) {
            url += "?token=" + java.net.URLEncoder.encode(token, "UTF-8").replace("+", "%20")
        }
        val request = Request.Builder().url(url).get().build()
        val response = ok.newCall(request).execute()
        val text = response.body.string()
        val code = response.code
        response.close()
        if (code < 200 || code >= 300) throw ApiError(code, url, text)
        // Парсинг {token}: строка → токен; null/отсутствует/пусто → null (auth выключен).
        val element = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) }
            .getOrNull() as? kotlinx.serialization.json.JsonObject
        val primitive = element?.get("token") as? kotlinx.serialization.json.JsonPrimitive
        primitive?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
    }

    private suspend fun execute(method: String, path: String, body: JsonElement?): String =
        withContext(Dispatchers.IO) {
            val url = baseUrl() + path
            var response = send(method, url, body, tokenProvider())

            // 401 → инвалидация токена + retry РОВНО один раз (web api.ts: apiFetch)
            if (response.code == 401) {
                response.close()
                onUnauthorized?.invoke()
                response = send(method, url, body, tokenProvider())
            }

            val text = response.body.string()
            response.close()
            if (!response.isSuccessful) throw ApiError(response.code, url, text)
            text
        }

    /**
     * Скачивание файла по АБСОЛЮТНОМУ URL (markdown-ссылка `/api/files?ctx=…&path=…`,
     * резолвнутая [soft.eac.agentsclient.ui.chat.rows.resolveRelativeMarkdownLinks]).
     * Фича владельца 19 дек: просмотр файлов чата внутри приложения (TEXT — оверлей,
     * OTHER — FileProvider), а не переход в браузер.
     *
     * Семантика как у [execute]: X-Token из tokenProvider, при 401 — вызов
     * [onUnauthorized] и повтор РОВНО ОДИН раз; !ok → ApiError. Read-таймаут поднят
     * до 60s (клиент-[ok] деривируется через newBuilder — пулы/диспетчер общие).
     * Чтение потоковое с hard-cap — эффективный лимит это min([downloadLimitBytes],
     * [maxBytes]) (превышение → [FileTooLargeException]); cap проверяется ДО записи
     * очередного чанка, чтобы буфер не превышал лимит ни на буфер (R13, nit).
     *
     * [maxBytes] (R13 L-1/G-T1): отдельный cap для TEXT-превью — ChatScreen передаёт
     * [TEXT_PREVIEW_MAX_DOWNLOAD_BYTES] (16 МБ), чтобы крупный .log не падал в кучу;
     * по умолчанию — общий [SERVER_FILE_MAX_DOWNLOAD_BYTES] (256 МБ, OTHER/gallery).
     *
     * Origin-guard X-Token (N8-F1, паритет с Coil-интерцептором AgentsClientApp): если
     * [AuthTokenHolder.serverOrigin] сконфигурирован, [downloadFile] качает только с этого
     * origin'а — чужой хост получает ApiError ещё до запроса, токен не утекает.
     */
    suspend fun downloadFile(
        absoluteUrl: String,
        /** Cap именно этого вызова (TEXT-превью передаёт свой лимит); общий конструкторный [downloadLimitBytes] — тоже потолок. */
        maxBytes: Long = SERVER_FILE_MAX_DOWNLOAD_BYTES,
    ): ServerFileDownload = withContext(Dispatchers.IO) {
        checkFileOriginForToken(absoluteUrl)
        val limit = minOf(downloadLimitBytes, maxBytes)

        val fileClient = ok.newBuilder()
            .readTimeout(FILE_DOWNLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        var response = sendGetWith(fileClient, absoluteUrl, tokenProvider())
        if (response.code == 401) {
            response.close()
            onUnauthorized?.invoke()
            response = sendGetWith(fileClient, absoluteUrl, tokenProvider())
        }

        response.use { resp ->
            if (!resp.isSuccessful) {
                // Тело ошибки сервера мало (< КБ): читаем целиком для ApiError-деталей.
                throw ApiError(resp.code, absoluteUrl, resp.body.string())
            }
            val input = resp.body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                // Кап проверяем ДО записи (R13, nit): буфер не превышает лимит даже на чанк.
                if (out.size() + n > limit) throw FileTooLargeException(limit)
                out.write(chunk, 0, n)
            }
            ServerFileDownload(filenameFromServerFileUrl(absoluteUrl), out.toByteArray())
        }
    }

    /**
     * Скачивание файла по абсолютному URL **стримингом прямо на диск** (задача 19 дек:
     * OTHER-файлы — apk/архивы — крупные, копить их в ByteArray рискованно на low-RAM
     * устройствах; 73-МБ debug APK ронял просмотрщик).
     *
     * Гейты/шапка/401-retry идентичны [downloadFile]: origin-guard ([checkFileOriginForToken]),
     * X-Token, один повтор при 401, !ok → ApiError, read-таймаут 60s. Тело копируется
     * потоково (`inputStream` → `FileOutputStream`) буфером [STREAM_COPY_BUFFER_BYTES] со
     * счётчиком байтов — в куче только буфер; превышение [downloadLimitBytes] → частичный
     * файл удаляется и бросается [FileTooLargeException]. Любая ошибка посередине тоже
     * убирает частичный файл (best-effort). Возвращает итоговый размер.
     *
     * [target] пишется с усечением (rwt) — повторная загрузка того же файла не накапливает.
     */
    suspend fun downloadToFile(absoluteUrl: String, target: java.io.File): Long = withContext(Dispatchers.IO) {
        checkFileOriginForToken(absoluteUrl)

        val fileClient = ok.newBuilder()
            .readTimeout(FILE_DOWNLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        var response = sendGetWith(fileClient, absoluteUrl, tokenProvider())
        if (response.code == 401) {
            response.close()
            onUnauthorized?.invoke()
            response = sendGetWith(fileClient, absoluteUrl, tokenProvider())
        }

        response.use { resp ->
            if (!resp.isSuccessful) {
                // Тело ошибки сервера мало (< КБ): читаем целиком для ApiError-деталей.
                throw ApiError(resp.code, absoluteUrl, resp.body.string())
            }
            try {
                val input = resp.body.byteStream()
                target.parentFile?.mkdirs()
                val chunk = ByteArray(STREAM_COPY_BUFFER_BYTES)
                var total = 0L
                java.io.FileOutputStream(target).use { out ->
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        // Кап проверяем ДО записи (R13, nit): на диск не ложится хвост сверх лимита.
                        if (total + n > downloadLimitBytes) throw FileTooLargeException(downloadLimitBytes)
                        out.write(chunk, 0, n)
                        total += n
                    }
                }
                total
            } catch (t: Throwable) {
                // Ошибка посередине (кап/обрыв сети/отмена) — частичный файл best-effort удаляем,
                // чтобы «Повторить» не открывал недокачанный хвост и кэш не копит мусор.
                runCatching { target.delete() }
                throw t
            }
        }
    }

    /**
     * Origin-guard X-Token внутри [downloadFile] (N8-F1): гейт `isServerFileUrl` жил только
     * у вызывающего — будущий вызывающий без гейта утечёт токен на чужой хост.
     * - `serverOrigin == null` → пропускаем (нет конфигурации; unit-тесты с MockWebServer);
     * - иначе URL обязан совпадать по scheme+host+port с настроенным сервером, иначе
     *   [ApiError] (status 0 — запрос не отправлялся).
     */
    private fun checkFileOriginForToken(absoluteUrl: String) {
        AuthTokenHolder.serverOrigin ?: return
        val url = with(okhttp3.HttpUrl.Companion) { absoluteUrl.toHttpUrlOrNull() }
            // Неразбористый URL — origin совпасть не может.
            ?: throw ApiError(0, absoluteUrl, "Файл с чужого хоста")
        if (!AuthTokenHolder.isServerUrl(url)) {
            throw ApiError(0, absoluteUrl, "Файл с чужого хоста")
        }
    }

    /** GET-запрос к произвольному клиенту с X-Token (общая шапка с [send], без JSON-тел). */
    private fun sendGetWith(client: OkHttpClient, url: String, token: String?): okhttp3.Response {
        val builder = Request.Builder().url(url).get()
        if (!token.isNullOrBlank()) builder.header("X-Token", token.trim())
        return client.newCall(builder.build()).execute()
    }

    private fun send(method: String, url: String, body: JsonElement?, token: String?): okhttp3.Response {
        val builder = Request.Builder().url(url)
        if (!token.isNullOrBlank()) builder.header("X-Token", token.trim())
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post(body?.let { requestBody(it) } ?: okhttp3.RequestBody.EMPTY)
            "PUT" -> builder.put(body?.let { requestBody(it) } ?: okhttp3.RequestBody.EMPTY)
            else -> error("Неизвестный метод: $method")
        }
        return ok.newCall(builder.build()).execute()
    }

    /** Тело JSON; при null — запрос без тела и без Content-Type ([okhttp3.RequestBody.EMPTY]). */
    private fun requestBody(body: JsonElement): okhttp3.RequestBody =
        // MediaTypes.jsonBody: обход broken-API артефакта 5.5.1 (см. MediaTypes.java)
        MediaTypes.jsonBody(body.toString())
}
