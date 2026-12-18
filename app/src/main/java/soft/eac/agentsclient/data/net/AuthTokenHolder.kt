package soft.eac.agentsclient.data.net

import okhttp3.HttpUrl

/**
 * Актуальный auth-токен для не-compose потребителей — OkHttp-интерцептора Coil-лоадера
 * (картинки `/api/files?…`Require X-Token; см. mobile-api-guide §3). Пишется из
 * RootApp при изменении настроек/ротации bootstrap-токена; читается интерцептором.
 *
 * [serverOrigin] — базовый URL настроенного сервера: интерцептор шлёт X-Token только
 * запросам к этому origin'у, чтобы токен не утекал на внешние хосты картинок из markdown
 * (ревью 19 дек №6).
 */
object AuthTokenHolder {
    @Volatile
    var token: String = ""

    @Volatile
    var serverOrigin: HttpUrl? = null

    /** Запрос адресован настроенному серверу (scheme+host+port совпадают)? */
    fun isServerUrl(url: HttpUrl): Boolean {
        val origin = serverOrigin ?: return false
        return url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port
    }
}
