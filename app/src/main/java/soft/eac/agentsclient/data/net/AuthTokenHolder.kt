package soft.eac.agentsclient.data.net

/**
 * Актуальный auth-токен для не-compose потребителей — OkHttp-интерцептора Coil-лоадера
 * (картинки `/api/files?...`Require X-Token; см. mobile-api-guide §3). Пишется из
 * RootApp при изменении настроек/ротации bootstrap-токена; читается интерцептором.
 */
object AuthTokenHolder {
    @Volatile
    var token: String = ""
}