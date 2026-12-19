package soft.eac.agentsclient.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import soft.eac.agentsclient.data.model.ProviderCfg
import soft.eac.agentsclient.data.model.SystemConfig

/**
 * Чистые тесты формы настроек (WP-5.1): dirty-diff buildUpdateConfigBody — только изменённые
 * поля, маскированные «***» секреты не уходят без изменения, парсинг/валидация чисел
 * по range-правилам server/src/api/config.ts validateConfigValues.
 */
class SettingsFormTest {

    private val empty = SystemConfig()

    // ---------- fromConfig ----------

    @Test
    fun `fromConfig заполняет дефолтами и маскирует authToken`() {
        val form = SettingsFormData.fromConfig(empty)
        assertEquals("3000", form.portText)
        assertEquals("200", form.maxHandoffsText)
        assertEquals("2", form.maxRecoveriesText)
        assertEquals("180", form.stallSecondsText) // 180000 ms / 1000
        assertEquals("50", form.maxUploadMbText)
        assertEquals(SettingsDefaults.RECOVERY_MODE_ROUTER, form.recoveryMode)
        assertEquals("", form.authToken) // токена нет → пусто

        val withToken = SettingsFormData.fromConfig(empty.copy(authToken = "***"))
        assertEquals(MASKED_SECRET, withToken.authToken)

        val full = SettingsFormData.fromConfig(
            SystemConfig(
                model = "eac-home-ai/Qwen4",
                port = 4000,
                providers = mapOf("eac-home-ai" to ProviderCfg(url = "http://x", apiKey = MASKED_SECRET)),
                maxHandoffs = 5,
                maxRecoveries = 1,
                stallTimeoutMs = 60_000L,
                maxUploadSizeMb = 2.5,
                recoveryMode = SettingsDefaults.RECOVERY_MODE_ORCHESTRATOR,
            )
        )
        assertEquals("eac-home-ai/Qwen4", full.model)
        assertEquals("eac-home-ai", full.selectedProviderId) // провайдер из префикса модели
        assertEquals("60", full.stallSecondsText)
        assertEquals("2.5", full.maxUploadMbText)
        assertEquals(MASKED_SECRET, full.providers.single().apiKey)
    }

    @Test
    fun `fromConfig выбирает провайдера — первый при неизвестном префиксе модели`() {
        val form = SettingsFormData.fromConfig(
            SystemConfig(
                model = "unknown/model-x",
                providers = mapOf("a" to ProviderCfg(), "b" to ProviderCfg()),
            )
        )
        assertEquals("a", form.selectedProviderId)
    }

    // ---------- dirty ----------

    @Test
    fun `форма из конфига — не dirty`() {
        val cfg = SystemConfig(model = "p/m", port = 3000, authToken = "***")
        assertFalse(isSettingsDirty(SettingsFormData.fromConfig(cfg), cfg))
    }

    @Test
    fun `пустой конфиг с дефолтами — не dirty (сравнение с дефолтами web)`() {
        // fromConfig подставляет дефолты; original пустой → effective == дефолтам → чисто.
        assertFalse(isSettingsDirty(SettingsFormData.fromConfig(empty), empty))
    }

    @Test
    fun `изменение любого поля делает форму dirty`() {
        val cfg = SystemConfig(port = 3000, maxHandoffs = 200, recoveryMode = "router_agent")
        val base = SettingsFormData.fromConfig(cfg)
        assertTrue(isSettingsDirty(base.copy(portText = "3001"), cfg))
        assertTrue(isSettingsDirty(base.copy(maxHandoffsText = "0"), cfg))
        assertTrue(isSettingsDirty(base.copy(stallSecondsText = "181"), cfg))
        assertTrue(isSettingsDirty(base.copy(maxUploadMbText = "51"), cfg))
        assertTrue(isSettingsDirty(base.copy(recoveryMode = SettingsDefaults.RECOVERY_MODE_ORCHESTRATOR), cfg))
        assertTrue(isSettingsDirty(base.copy(model = "p/other"), cfg))
        assertTrue(isSettingsDirty(base.copy(authToken = "newtoken123"), cfg))
    }

    @Test
    fun `authToken и ключ провайдера без изменения — не dirty`() {
        val cfg = SystemConfig(
            authToken = "***",
            providers = mapOf("p" to ProviderCfg(url = "http://x", apiKey = MASKED_SECRET)),
        )
        val base = SettingsFormData.fromConfig(cfg)
        assertFalse(areProvidersDirty(base, cfg))
        assertFalse(isSettingsDirty(base, cfg))
        // Пользователь «потрогал» поле токена, но вернул «***» → trim-сравнение чистое.
        assertFalse(isSettingsDirty(base.copy(authToken = "  $MASKED_SECRET "), cfg))
    }

    @Test
    fun `добавление и удаление провайдера — dirty`() {
        val cfg = SystemConfig(providers = mapOf("p" to ProviderCfg(url = "http://x")))
        val base = SettingsFormData.fromConfig(cfg)
        // Удаление существующего провайдера → dirty.
        assertTrue(areProvidersDirty(base.copy(providers = emptyList()), cfg))
        // Новая пустая строка сама по себе не dirty (web: payload пропускает пустые id).
        assertFalse(areProvidersDirty(base.copy(providers = base.providers + SettingsProviderEntry()), cfg))
        // Пустая строка с заполненным url → dirty.
        assertTrue(
            areProvidersDirty(
                base.copy(providers = base.providers + SettingsProviderEntry(url = "http://new")),
                cfg,
            )
        )
    }

    // ---------- buildUpdateConfigBody: только изменённые поля ----------

    @Test
    fun `ничего не изменилось — пустое тело, тело null не нужно (body пуст)`() {
        val cfg = SystemConfig(model = "p/m", port = 3000)
        val draft = buildUpdateConfigBody(cfg, SettingsFormData.fromConfig(cfg))
        assertTrue(draft.errors.isEmpty())
        assertNotNull(draft.body)
        assertEquals(soft.eac.agentsclient.data.model.UpdateConfigBody(), draft.body)
    }

    @Test
    fun `изменён только port — остальные поля опущены`() {
        val cfg = SystemConfig(port = 3000)
        val form = SettingsFormData.fromConfig(cfg).copy(portText = "4000")
        val draft = buildUpdateConfigBody(cfg, form)
        assertTrue(draft.errors.isEmpty())
        assertEquals(4000, draft.body?.port)
        assertNull(draft.body?.model)
        assertNull(draft.body?.maxHandoffs)
        assertNull(draft.body?.maxRecoveries)
        assertNull(draft.body?.stallTimeoutMs)
        assertNull(draft.body?.maxUploadSizeMb)
        assertNull(draft.body?.recoveryMode)
        assertNull(draft.body?.providers)
        assertNull(draft.body?.authToken)
    }

    @Test
    fun `authToken с маской не уходит, новый токен уходит trimmed`() {
        val cfg = SystemConfig(authToken = "***")
        val form = SettingsFormData.fromConfig(cfg)
        assertNull(buildUpdateConfigBody(cfg, form).body?.authToken)

        val draft = buildUpdateConfigBody(cfg, form.copy(authToken = "  secret-token-123 "))
        assertEquals("secret-token-123", draft.body?.authToken)
    }

    @Test
    fun `очистка токена — уходит пустая строка (сервер очищает authToken)`() {
        val cfg = SystemConfig(authToken = "***")
        val form = SettingsFormData.fromConfig(cfg).copy(authToken = "")
        assertEquals("", buildUpdateConfigBody(cfg, form).body?.authToken)
    }

    @Test
    fun `masked ключ провайдера уходит как есть — сервер сохранит существующий ключ`() {
        val cfg = SystemConfig(providers = mapOf("p" to ProviderCfg(url = "http://x", apiKey = MASKED_SECRET)))
        val form = SettingsFormData.fromConfig(cfg).copy(
            providers = listOf(SettingsProviderEntry(id = "p", url = "http://y", apiKey = MASKED_SECRET)),
        )
        val draft = buildUpdateConfigBody(cfg, form)
        assertTrue(draft.errors.isEmpty())
        assertEquals("http://y", draft.body?.providers?.get("p")?.url)
        assertEquals(MASKED_SECRET, draft.body?.providers?.get("p")?.apiKey)
    }

    @Test
    fun `удаление провайдера — словарь providers без удалённого id`() {
        val cfg = SystemConfig(
            providers = mapOf(
                "a" to ProviderCfg(url = "http://a"),
                "b" to ProviderCfg(url = "http://b"),
            )
        )
        val form = SettingsFormData.fromConfig(cfg).copy(
            providers = listOf(SettingsProviderEntry(id = "a", url = "http://a")),
        )
        val sent = buildUpdateConfigBody(cfg, form).body?.providers
        assertNotNull(sent)
        assertEquals(setOf("a"), sent?.keys)
    }

    @Test
    fun `stallTimeoutMs переводится из секунд в миллисекунды`() {
        val cfg = SystemConfig()
        val form = SettingsFormData.fromConfig(cfg).copy(stallSecondsText = "300")
        assertEquals(300_000L, buildUpdateConfigBody(cfg, form).body?.stallTimeoutMs!!)
    }

    // ---------- валидация (server config.ts validateConfigValues) ----------

    @Test
    fun `port вне диапазона 1-65535 — ошибка и тело null`() {
        val cfg = SystemConfig()
        for (bad in listOf("0", "65536", "abc", "", "-1")) {
            val draft = buildUpdateConfigBody(cfg, SettingsFormData.fromConfig(cfg).copy(portText = bad))
            assertTrue("port=$bad", draft.errors.containsKey("port"))
            assertNull(draft.body)
        }
    }

    @Test
    fun `отрицательные счётчики и нулевые таймауты — ошибки`() {
        val cfg = SystemConfig()
        val base = SettingsFormData.fromConfig(cfg)
        assertTrue(buildUpdateConfigBody(cfg, base.copy(maxHandoffsText = "-1")).errors.containsKey("maxHandoffs"))
        assertTrue(buildUpdateConfigBody(cfg, base.copy(maxRecoveriesText = "-2")).errors.containsKey("maxRecoveries"))
        assertTrue(buildUpdateConfigBody(cfg, base.copy(stallSecondsText = "0")).errors.containsKey("stallTimeoutMs"))
        assertTrue(buildUpdateConfigBody(cfg, base.copy(maxUploadMbText = "0")).errors.containsKey("maxUploadSizeMb"))
        assertTrue(buildUpdateConfigBody(cfg, base.copy(maxUploadMbText = "x")).errors.containsKey("maxUploadSizeMb"))
    }

    @Test
    fun `неизвестный recoveryMode — ошибка`() {
        val cfg = SystemConfig()
        val draft = buildUpdateConfigBody(cfg, SettingsFormData.fromConfig(cfg).copy(recoveryMode = "magic"))
        assertTrue(draft.errors.containsKey("recoveryMode"))
        assertNull(draft.body)
    }

    // ---------- requiresRestart (port/authToken → рестарт сервера) ----------

    @Test
    fun `смена порта требует перезапуск`() {
        val cfg = SystemConfig(port = 3000)
        val draft = buildUpdateConfigBody(cfg, SettingsFormData.fromConfig(cfg).copy(portText = "4000"))
        assertTrue(draft.requiresRestart)
        assertEquals(4000, draft.body?.port)
    }

    @Test
    fun `смена authToken требует перезапуск`() {
        val cfg = SystemConfig(authToken = "***")
        val form = SettingsFormData.fromConfig(cfg).copy(authToken = "brand-new-token-123456")
        val draft = buildUpdateConfigBody(cfg, form)
        assertTrue(draft.requiresRestart)
        assertEquals("brand-new-token-123456", draft.body?.authToken)

        // Очистка токена — тоже требует перезапуск (старый токен перестанет проходить).
        val cleared = buildUpdateConfigBody(cfg, SettingsFormData.fromConfig(cfg).copy(authToken = ""))
        assertTrue(cleared.requiresRestart)
        assertEquals("", cleared.body?.authToken)
    }

    @Test
    fun `без порта и токена рестарт не требуется`() {
        val cfg = SystemConfig(model = "p/m", maxHandoffs = 5)
        val form = SettingsFormData.fromConfig(cfg).copy(maxHandoffsText = "10")
        val draft = buildUpdateConfigBody(cfg, form)
        assertFalse(draft.requiresRestart)
        assertEquals(10, draft.body?.maxHandoffs)
        assertNull(draft.body?.port)
        assertNull(draft.body?.authToken)
    }

    @Test
    fun `без изменений — пустое тело (все поля null) и без перезапуска`() {
        val cfg = SystemConfig(model = "p/m", port = 3000)
        val draft = buildUpdateConfigBody(cfg, SettingsFormData.fromConfig(cfg))
        assertNotNull(draft.body) // пустой body — как в существующем тесте «ничего не изменилось»
        assertEquals(soft.eac.agentsclient.data.model.UpdateConfigBody(), draft.body)
        assertFalse(draft.requiresRestart)
    }

    @Test
    fun `парсеры чисел — граничные значения`() {
        assertEquals(1, parsePortText("1")!!)
        assertEquals(65535, parsePortText("65535")!!)
        assertNull(parsePortText("65536"))
        assertEquals(0, parseCountText("0")!!)
        assertNull(parseCountText("-1"))
        assertEquals(1000L, parseStallSecondsText("1")!!)
        assertNull(parseStallSecondsText("0"))
        assertEquals(2.5, parseUploadMbText("2.5")!!, 1e-9)
        assertNull(parseUploadMbText("0"))
        assertNull(parseUploadMbText("NaN"))
    }
}
