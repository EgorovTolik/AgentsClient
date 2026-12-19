package soft.eac.agentsclient.ui.settings

import soft.eac.agentsclient.data.model.ProviderCfg
import soft.eac.agentsclient.data.model.SystemConfig
import soft.eac.agentsclient.data.model.UpdateConfigBody

// ============ Чистая логика формы настроек (WP-5.1) ============
// Зеркало web/src/SettingsPage.tsx + контрактов server/src/api/config.ts:
// одна форма (model/port/providers/limits/recoveryMode/authToken), dirty-diff при сохранении —
// в PUT /api/config уходят только изменённые поля (merge-семантика сервера), маскированные
// "***" секреты без изменения пользователя не отправляются.

/** Маркер замаскированного ключа/токена — совпадает с серверным MASKED_API_KEY (config.ts). */
const val MASKED_SECRET = "***"

/** Дефолты числовых полей (web SettingsPage: value ?? 3000/200/2/180000/50; "router_agent"). */
object SettingsDefaults {
    const val PORT = 3000
    const val MAX_HANDOFFS = 200
    const val MAX_RECOVERIES = 2
    const val STALL_TIMEOUT_MS = 180_000L
    const val MAX_UPLOAD_SIZE_MB = 50.0

    /** Значения enum recoveryMode (server config.ts validateConfigValues). */
    const val RECOVERY_MODE_ROUTER = "router_agent"
    const val RECOVERY_MODE_ORCHESTRATOR = "orchestrator_check"
    val RECOVERY_MODES = listOf(RECOVERY_MODE_ROUTER, RECOVERY_MODE_ORCHESTRATOR)
}

/** Одна запись провайдера в форме (web ProviderEntry). */
data class SettingsProviderEntry(
    val id: String = "",
    val url: String = "",
    val apiKey: String = "",
)

/**
 * Состояние формы настроек (#/settings). Числовые поля — строки (текст инпута), чтобы
 * пользователь мог стереть значение при вводе; нормализация/валидация — при dirty/save.
 *
 * @param selectedProviderId выбранный провайдер в секции «Модель» (не часть dirty-сравнения —
 *   как в web это отдельный state, а не поле config).
 */
data class SettingsFormData(
    val model: String = "",
    val selectedProviderId: String = "",
    val portText: String = "",
    val maxHandoffsText: String = "",
    val maxRecoveriesText: String = "",
    val stallSecondsText: String = "",
    val maxUploadMbText: String = "",
    val recoveryMode: String = SettingsDefaults.RECOVERY_MODE_ROUTER,
    val authToken: String = "",
    val providers: List<SettingsProviderEntry> = emptyList(),
) {
    companion object {
        /**
         * Инициализация формы из GET /api/config (зеркало load() в SettingsPage.tsx):
         * тексты числовых полей — значение или дефолт; stallTimeoutMs показывается в секундах;
         * секретные значения маскируются «***» (так их отдал сервер); выбранный провайдер —
         * префикс текущей модели (если есть в конфиге) либо первый провайдер.
         */
        fun fromConfig(cfg: SystemConfig): SettingsFormData {
            val entries = cfg.providers.entries.map { (id, p) ->
                SettingsProviderEntry(id = id, url = p.url ?: "", apiKey = p.apiKey ?: "")
            }
            val model = cfg.model ?: ""
            val provId = model.substringBefore('/', "")
            val selected = when {
                entries.any { it.id == provId } -> provId
                entries.isNotEmpty() -> entries.first().id
                else -> ""
            }
            return SettingsFormData(
                model = model,
                selectedProviderId = selected,
                portText = (cfg.port ?: SettingsDefaults.PORT).toString(),
                maxHandoffsText = (cfg.maxHandoffs ?: SettingsDefaults.MAX_HANDOFFS).toString(),
                maxRecoveriesText = (cfg.maxRecoveries ?: SettingsDefaults.MAX_RECOVERIES).toString(),
                stallSecondsText = ((cfg.stallTimeoutMs ?: SettingsDefaults.STALL_TIMEOUT_MS) / 1000).toString(),
                maxUploadMbText = formatUploadMb(cfg.maxUploadSizeMb),
                recoveryMode = cfg.recoveryMode ?: SettingsDefaults.RECOVERY_MODE_ROUTER,
                authToken = if (!cfg.authToken.isNullOrEmpty()) MASKED_SECRET else "",
                providers = entries,
            )
        }

        /** maxUploadSizeMb → текст без «.0» у целых (web числовой input). */
        private fun formatUploadMb(value: Double?): String {
            val v = value ?: SettingsDefaults.MAX_UPLOAD_SIZE_MB
            return if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
        }
    }
}

// ---------- Парсинг/валидация числовых полей ----------

/** Целое ≥ min, иначе null (server validateConfigValues: intInRange). */
private fun parseBoundedInt(text: String, min: Int, max: Int): Int? =
    text.trim().toIntOrNull()?.takeIf { it >= min && it <= max }

/** port: целое 1–65535 (server config.ts: check("port", …, intInRange(v, 1, 65535))). */
fun parsePortText(text: String): Int? = parseBoundedInt(text, 1, 65535)

/** maxHandoffs/maxRecoveries: целое ≥ 0 (server: intInRange(v, 0, MAX_SAFE_INTEGER)). */
fun parseCountText(text: String): Int? = parseBoundedInt(text, 0, Int.MAX_VALUE)

/** Таймаут зависшей сессии в секундах: целое > 0 (web показывает ms/1000; сервер — ms > 0). */
fun parseStallSecondsText(text: String): Long? =
    parseBoundedInt(text, 1, Int.MAX_VALUE)?.toLong()?.times(1000L)

/** Макс. размер файла (МБ): число > 0 (сервер принимает и дробные). */
fun parseUploadMbText(text: String): Double? =
    text.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }

// ---------- Dirty-сравнение (web anyDirty) ----------

/**
 * Есть ли несохранённые изменения: каждое поле сравнивается с оригиналом (или дефолтом,
 * если поля в конфиге нет); нераспарсенное значение тоже считается dirty — сохранение
 * блокируется валидацией ([buildUpdateConfigBody] вернёт ошибки).
 */
fun isSettingsDirty(form: SettingsFormData, original: SystemConfig): Boolean {
    if (form.model != (original.model ?: "")) return true
    if (parsePortText(form.portText) == null ||
        parsePortText(form.portText) != (original.port ?: SettingsDefaults.PORT)
    ) return true
    if (parseCountText(form.maxHandoffsText) == null ||
        parseCountText(form.maxHandoffsText) != (original.maxHandoffs ?: SettingsDefaults.MAX_HANDOFFS)
    ) return true
    if (parseCountText(form.maxRecoveriesText) == null ||
        parseCountText(form.maxRecoveriesText) != (original.maxRecoveries ?: SettingsDefaults.MAX_RECOVERIES)
    ) return true
    if (parseStallSecondsText(form.stallSecondsText) == null ||
        parseStallSecondsText(form.stallSecondsText) != (original.stallTimeoutMs ?: SettingsDefaults.STALL_TIMEOUT_MS)
    ) return true
    val upload = parseUploadMbText(form.maxUploadMbText)
    if (upload == null || upload != (original.maxUploadSizeMb ?: SettingsDefaults.MAX_UPLOAD_SIZE_MB)) return true
    if (form.recoveryMode != (original.recoveryMode ?: SettingsDefaults.RECOVERY_MODE_ROUTER)) return true
    if (areProvidersDirty(form, original)) return true
    // authToken: отправлять только при реальном изменении — «***» без изменений не dirty.
    val origDisplay = if (!original.authToken.isNullOrEmpty()) MASKED_SECRET else ""
    if (form.authToken.trim() != origDisplay) return true
    return false
}

/** Отличается ли запись провайдера от серверной: "***"/пустой ключ = «оставь текущий» (web merge). */
private fun providerEntryDiffers(entry: SettingsProviderEntry, cfg: ProviderCfg?): Boolean {
    if (cfg == null) return true // новый провайдер (или переименованный id)
    val sentKey = entry.apiKey.trim()
    val keyChanged = sentKey.isNotEmpty() && sentKey != MASKED_SECRET
    return entry.url.trim() != (cfg.url ?: "") || keyChanged
}

/**
 * Providers dirty (web: JSON.stringify сравнение списка): изменился состав id, любое поле
 * записи или появилась пустая строка с заполненными полями. Удаление провайдера покрыто
 * сравнением множеств id.
 */
fun areProvidersDirty(form: SettingsFormData, original: SystemConfig): Boolean {
    val formIds = form.providers.map { it.id.trim() }.filter { it.isNotEmpty() }
    if (formIds.toSet() != original.providers.keys) return true
    if (form.providers.any { it.id.trim().isNotEmpty() && providerEntryDiffers(it, original.providers[it.id.trim()]) }) return true
    return form.providers.any { it.id.trim().isEmpty() && (it.url.isNotBlank() || it.apiKey.isNotBlank()) }
}

// ---------- Сборка тела PUT /api/config ----------

/** Результат dirty-diff: тело (null при ошибках валидации) + карта field → сообщение. */
data class SettingsDraft(
    val body: UpdateConfigBody?,
    val errors: Map<String, String>,
    /**
     * Тело меняет port или authToken → серверу требуется перезапуск (mobile-api-guide.md §3.4/§2.3:
     * ротация токена и смена порта применяются только после рестарта; config.ts сам не рестартует).
     * Нет поля host в форме — «host» из спеки отсутствует в /api/config.
     */
    val requiresRestart: Boolean = false,
)

/**
 * Dirty-diff формы → [UpdateConfigBody] (merge-семантика PUT /api/config):
 * только изменённые поля; authToken «***»/без изменений — опускается (иначе сервер затёр бы
 * токен); providers уходят полным словарём только при изменении (сервер заменяет словарь целиком).
 * Сообщения об ошибках повторяют range-валидацию server config.ts validateConfigValues.
 */
fun buildUpdateConfigBody(original: SystemConfig, form: SettingsFormData): SettingsDraft {
    val errors = linkedMapOf<String, String>()
    var body = UpdateConfigBody()

    if (form.model != (original.model ?: "")) body = body.copy(model = form.model)

    when (val port = parsePortText(form.portText)) {
        null -> errors["port"] = "Порт сервера: целое число 1–65535"
        else -> if (port != (original.port ?: SettingsDefaults.PORT)) body = body.copy(port = port)
    }
    when (val handoffs = parseCountText(form.maxHandoffsText)) {
        null -> errors["maxHandoffs"] = "Макс. передач: целое ≥ 0"
        else -> if (handoffs != (original.maxHandoffs ?: SettingsDefaults.MAX_HANDOFFS)) body = body.copy(maxHandoffs = handoffs)
    }
    when (val recoveries = parseCountText(form.maxRecoveriesText)) {
        null -> errors["maxRecoveries"] = "Макс. восстановлений: целое ≥ 0"
        else -> if (recoveries != (original.maxRecoveries ?: SettingsDefaults.MAX_RECOVERIES)) body = body.copy(maxRecoveries = recoveries)
    }
    when (val stallMs = parseStallSecondsText(form.stallSecondsText)) {
        null -> errors["stallTimeoutMs"] = "Таймаут зависшей сессии: целое > 0 секунд"
        else -> if (stallMs != (original.stallTimeoutMs ?: SettingsDefaults.STALL_TIMEOUT_MS)) body = body.copy(stallTimeoutMs = stallMs)
    }
    when (val uploadMb = parseUploadMbText(form.maxUploadMbText)) {
        null -> errors["maxUploadSizeMb"] = "Размер файла: число > 0 МБ"
        else -> if (uploadMb != (original.maxUploadSizeMb ?: SettingsDefaults.MAX_UPLOAD_SIZE_MB)) body = body.copy(maxUploadSizeMb = uploadMb)
    }
    if (!SettingsDefaults.RECOVERY_MODES.contains(form.recoveryMode)) {
        errors["recoveryMode"] = "Режим восстановления: router_agent или orchestrator_check"
    } else if (form.recoveryMode != (original.recoveryMode ?: SettingsDefaults.RECOVERY_MODE_ROUTER)) {
        body = body.copy(recoveryMode = form.recoveryMode)
    }

    // authToken: не тронуто (= «***» при наличии токена, либо пусто) → опускаем; иначе шлём как есть —
    // сервер (config.ts): "***"/absent → оставить текущий, "" → очистить, строка ≥ 8 символов → заменить.
    val origTokenDisplay = if (!original.authToken.isNullOrEmpty()) MASKED_SECRET else ""
    val sentToken = form.authToken.trim()
    if (sentToken != origTokenDisplay) body = body.copy(authToken = sentToken)

    // Providers: полный словарь только при dirty (сервер заменяет current.providers целиком).
    if (areProvidersDirty(form, original)) {
        val map = linkedMapOf<String, ProviderCfg>()
        for (e in form.providers) {
            val id = e.id.trim()
            if (id.isEmpty()) continue // пустой id — как в web: не попадает в payload
            map[id] = ProviderCfg(url = e.url.trim(), apiKey = e.apiKey.trim())
        }
        body = body.copy(providers = map)
    }

    val finalBody = if (errors.isEmpty()) body else null
    return SettingsDraft(
        body = finalBody,
        errors = errors,
        requiresRestart = finalBody?.let { it.port != null || it.authToken != null } == true,
    )
}
