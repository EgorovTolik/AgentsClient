package soft.eac.agentsclient.data.net

import java.net.URLEncoder

/**
 * Построение WS-URL сервера multiagents из базового http(s)-адреса.
 *
 * Контракт (web api.ts: wsUrl(), server слушает строго корень + /ws):
 * - `http://host:3000` → `ws://host:3000/ws`;
 * - `https://host`     → `wss://host/ws`;
 * - хвостовые слэши baseUrl нормализуются; путь в baseUrl игнорируется;
 * - [token] пуст или null → без query-строки; иначе `?token=<urlencoded>`
 *   (кодирование как encodeURIComponent в JS: пробел → `%20`, а не `+`).
 *
 * Чистая функция — тестируется на JVM без OkHttp.
 *
 * @param baseUrl адрес сервера, например `http://192.168.1.10:3000` (схема http/https).
 * @param token   токен авторизации для query-параметра `token` (null — без авторизации).
 */
fun buildWsUrl(baseUrl: String, token: String?): String {
    // Нормализация: trim + удаление хвостовых слэшей (в т.ч. «http://host///»).
    var base = baseUrl.trim()
    while (base.endsWith("/")) base = base.dropLast(1)

    // Схема и authority до первого '/': всё, что после пути, отбрасываем.
    val schemeSep = base.indexOf("://")
    val scheme = if (schemeSep > 0) base.substring(0, schemeSep).lowercase() else "http"
    val rest = if (schemeSep > 0) base.substring(schemeSep + 3) else base
    val authority = rest.substringBefore('/').lowercase()

    val wsScheme = if (scheme == "https") "wss" else "ws"
    val query = if (token.isNullOrEmpty()) {
        ""
    } else {
        "?token=" + URLEncoder.encode(token, "UTF-8").replace("+", "%20")
    }
    return "$wsScheme://$authority/ws$query"
}
