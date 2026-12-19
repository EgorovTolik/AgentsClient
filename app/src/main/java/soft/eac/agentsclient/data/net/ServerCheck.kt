package soft.eac.agentsclient.data.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Результат проверки соединения с сервером. */
data class ServerCheckResult(
    val ok: Boolean,
    /** Человекочитаемое сообщение (русский), пригодное для показа в UI. */
    val message: String,
    /** HTTP-код ответа (0 = соединения не было). */
    val httpStatus: Int = 0,
)

/**
 * Минимальная проверка доступности сервера multiagents: GET /api/config с опциональным
 * X-Token. Используется экраном подключения (WP-0.3); полноценный REST-клиент — WP-1.2.
 */
object ServerCheck {

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    suspend fun check(baseUrl: String, token: String): ServerCheckResult =
        withContext(Dispatchers.IO) {
            val url = baseUrl.trim().trimEnd('/')
            if (url.isBlank()) {
                return@withContext ServerCheckResult(false, "Не указан адрес сервера")
            }
            // Невалидный URL — до полей OkHttp не доходим: Builder.url(...) кидает
            // IllegalArgumentException (крэш ConnectScreen), парсим заранее.
            val apiUrl = "$url/api/config".toHttpUrlOrNull()
                ?: return@withContext ServerCheckResult(
                    false,
                    "Некорректный адрес «$url» — ожидается формат http://host[:port]",
                )
            val requestBuilder = Request.Builder().url(apiUrl)
            if (token.isNotBlank()) requestBuilder.header("X-Token", token.trim())
            try {
                client.newCall(requestBuilder.build()).execute().use { response ->
                    when (response.code) {
                        200 -> ServerCheckResult(true, "Сервер доступен", 200)
                        401 -> ServerCheckResult(false, "Сервер отвечает, но токен отклонён (401)", 401)
                        403 -> ServerCheckResult(false, "Сервер ответил 403 — доступ запрещён", 403)
                        else -> ServerCheckResult(false, "Сервер ответил HTTP ${response.code}", response.code)
                    }
                }
            } catch (e: Exception) {
                ServerCheckResult(
                    false,
                    "Не удалось подключиться: ${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
}
