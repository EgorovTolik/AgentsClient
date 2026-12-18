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
    private val ok: OkHttpClient = defaultOkHttp()
) {
    private fun baseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    suspend fun getJson(path: String): String = execute("GET", path, null)

    suspend fun postJson(path: String, body: JsonElement?): String = execute("POST", path, body)

    suspend fun putJson(path: String, body: JsonElement?): String = execute("PUT", path, body)

    suspend fun deleteJson(path: String): String = execute("DELETE", path, null)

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
