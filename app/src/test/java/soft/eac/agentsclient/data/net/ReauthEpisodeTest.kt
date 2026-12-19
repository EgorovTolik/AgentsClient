package soft.eac.agentsclient.data.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Машина состояний close-before-open эпизодов ([ReauthEpisodes], web api.ts iter4 #3):
 * два+ эпизода подряд «connect→close до open» при живом токене → один reauth-захват;
 * успешный onopen сбрасывает счётчик и взводит reauth-право заново.
 */
class ReauthEpisodeTest {

    @Test
    fun `один неудачный эпизод — backoff без reauth`() {
        val r = ReauthEpisodes()
        // Сервер просто лежал: первая неудача ничего не триггерит (ретрай обычно проходит).
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true))
    }

    @Test
    fun `два неудачных эпизода подряд — suspect ровно один раз`() {
        val r = ReauthEpisodes()
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true)) // эпизод 1
        assertTrue(r.recordCloseBeforeOpen(hasLiveToken = true))  // эпизод 2 → reauth
        // Третий подряд — reauth за эпизод уже потрачен (до onOpen права нет).
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true))
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true))
    }

    @Test
    fun `успешный onopen между эпизодами сбрасывает счётчик`() {
        val r = ReauthEpisodes()
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true))
        r.recordOpen() // успешный коннект — streak обнулён
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true)) // новая серия начинается заново
        assertTrue(r.recordCloseBeforeOpen(hasLiveToken = true))  // ≥2 подряд — suspect
    }

    @Test
    fun `после suspect и успеха — снова обычный цикл`() {
        val r = ReauthEpisodes()
        r.recordCloseBeforeOpen(hasLiveToken = true)
        assertTrue(r.recordCloseBeforeOpen(hasLiveToken = true)) // suspect #1
        r.recordOpen() // reauth удался, соединение поднялось
        // Вторая ротация токена за сессию должна триггериться заново (web итер. #5 #1).
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true))
        assertTrue(r.recordCloseBeforeOpen(hasLiveToken = true)) // suspect #2
    }

    @Test
    fun `при auth-off (пустой токен) reauth не триггерится`() {
        val r = ReauthEpisodes()
        for (i in 0 until 5) {
            assertFalse("эпизод $i", r.recordCloseBeforeOpen(hasLiveToken = false))
        }
        // И после onopen всё равно нет — пустой токен: rebootstrap смысла не имеет.
        r.recordOpen()
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = false))
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = false))
    }

    @Test
    fun `порядок — только close-before-open эпизоды считаются`() {
        val r = ReauthEpisodes()
        // WsClient не зовёт recordCloseBeforeOpen для эпизодов с onopen — эмулируем:
        // серия open→open не копит streak; suspect возникает только после серии
        // close-before-open.
        repeat(6) {
            r.recordOpen()
            r.recordOpen()
        }
        assertFalse(r.recordCloseBeforeOpen(hasLiveToken = true))
        assertTrue(r.recordCloseBeforeOpen(hasLiveToken = true))
    }
}
