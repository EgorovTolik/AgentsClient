package soft.eac.agentsclient.data.net

import org.junit.Assert.assertEquals
import org.junit.Test

class WsUrlTest {

    @Test
    fun httpBecomesWs() {
        assertEquals("ws://host:3000/ws", buildWsUrl("http://host:3000", null))
    }

    @Test
    fun httpsBecomesWss() {
        assertEquals("wss://example.com/ws", buildWsUrl("https://example.com", null))
    }

    @Test
    fun trailingSlashNormalized() {
        assertEquals("ws://host:3000/ws", buildWsUrl("http://host:3000/", null))
        assertEquals("ws://host:3000/ws", buildWsUrl("http://host:3000///", null))
    }

    @Test
    fun pathInBaseUrlIsIgnored() {
        // Сервер слушает только корень + /ws — путь в baseUrl отбрасывается.
        assertEquals("ws://host:3000/ws", buildWsUrl("http://host:3000/some/path", null))
        assertEquals("wss://example.com/ws", buildWsUrl("https://example.com/web/index.html", null))
    }

    @Test
    fun portPreserved() {
        assertEquals("ws://192.168.1.10:8443/ws", buildWsUrl("http://192.168.1.10:8443", null))
    }

    @Test
    fun tokenAppended() {
        assertEquals(
            "ws://host:3000/ws?token=abc123",
            buildWsUrl("http://host:3000", "abc123"),
        )
    }

    @Test
    fun tokenUrlEncodedSpaceAndCyrillic() {
        // Пробел → %20 (семантика encodeURIComponent), кириллица → UTF-8 percent-encoding.
        val url = buildWsUrl("http://host:3000", "a b")
        assertEquals("ws://host:3000/ws?token=a%20b", url)
        val cyr = buildWsUrl("http://host:3000", "токен")
        assertEquals("ws://host:3000/ws?token=%D1%82%D0%BE%D0%BA%D0%B5%D0%BD", cyr)
        // Спецсимволы тоже кодируются.
        assertEquals(
            "ws://host:3000/ws?token=a%26b%3Dc",
            buildWsUrl("http://host:3000", "a&b=c"),
        )
    }

    @Test
    fun emptyOrNullTokenMeansNoQuery() {
        assertEquals("ws://host:3000/ws", buildWsUrl("http://host:3000", null))
        assertEquals("ws://host:3000/ws", buildWsUrl("http://host:3000", ""))
    }

    @Test
    fun schemeCaseInsensitive() {
        assertEquals("wss://example.com/ws", buildWsUrl("HTTPS://Example.COM", null))
    }
}
