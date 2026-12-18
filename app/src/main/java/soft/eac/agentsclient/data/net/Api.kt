package soft.eac.agentsclient.data.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import soft.eac.agentsclient.data.model.*
import java.net.URLEncoder

/**
 * Типизированные обёртки над REST-эндпоинтами multiagents (WP-1.2).
 * Путь строится с encodeURIComponent для id; тела кодируются через encode()
 * (null опускаются рекурсивно — merge-семантика сервера; явные false/0/"" уходят в запрос).
 * Источник форм — TS-модели server/src/api и api-types.ts.
 */
class MultiagentsApi(private val rest: RestClient) {

    // encodeDefaults = true + рекурсивная фильтрация null: merge-семантика сервера —
    // явные false/0/пустая строка уходят в запрос, только null (не задано) опускается.
    private val writeJson = Json { encodeDefaults = true }

    private inline fun <reified T> encode(body: T): JsonElement =
        pruneNulls(writeJson.encodeToJsonElement(body))

    private fun pruneNulls(el: JsonElement): JsonElement = when (el) {
        is JsonObject -> JsonObject(el.filterValues { it !is JsonNull }.mapValues { pruneNulls(it.value) })
        is JsonArray -> JsonArray(el.map { pruneNulls(it) })
        else -> el
    }

    // ---------- helpers ----------

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun query(params: Map<String, String>): String =
        params.entries.joinToString("&", prefix = "?") { (k, v) -> "${enc(k)}=${enc(v)}" }

    private suspend inline fun <reified T> getDecoded(path: String): T {
        val text = rest.getJson(path)
        return ServerJson.decodeFromString(text)
    }

    private suspend inline fun <reified T> postDecoded(path: String, body: JsonElement? = null): T {
        val text = rest.postJson(path, body)
        return ServerJson.decodeFromString(text)
    }

    // ---------- auth (bootstrap-handshake, §2.1 mobile-api-guide.md) ----------

    /**
     * Перехват актуального токена сервера: GET /api/auth/bootstrap?token=<сырой токен>.
     * 200 с `{"token":…}` → свежий токен; `{"token":null}` (auth выключен) → null —
     * вызывающий фолбэчит на сырой токен; 401/прочие !ok → ApiError (токен мёртв).
     */
    suspend fun bootstrap(): String? = rest.bootstrap()

    // ---------- agents ----------

    suspend fun agents(): List<AgentInfo> = getDecoded("/api/agents")

    suspend fun agentDetail(id: String): AgentDetail = getDecoded("/api/agents/${enc(id)}/detail")

    suspend fun updateAgent(id: String, body: UpdateAgentBody) {
        rest.putJson("/api/agents/${enc(id)}", encode(body))
    }

    /**
     * PUT /api/agents/:id с телом-патчем «как есть» (Known issue #1 из results-wp-1.2.md §5):
     * encode() рекурсивно опускает null, поэтому явный сброс model/thinkingLevel (сервер
     * agents.ts: `model !== undefined && null` → delete cfg.model) через [UpdateAgentBody]
     * не проходит. Здесь patch сериализуется без фильтрации — JsonNull-ключи уходят в запрос.
     * Тело строит UI-слой (dirty-diff AgentPatchBuilder): только изменённые поля, сбросы — JsonNull.
     */
    suspend fun updateAgentRaw(id: String, patch: JsonObject) {
        rest.putJson("/api/agents/${enc(id)}", patch)
    }

    // ---------- contexts (метаданные и сообщения; список контекстов — только WS) ----------

    suspend fun contextMeta(id: String): ContextInfo = getDecoded("/api/contexts/${enc(id)}")

    /** Возвращает список сообщений (сервер отдаёт { messages: [...] }). */
    suspend fun contextMessages(id: String): List<ChatMessage> =
        getDecoded<ContextMessagesResponse>("/api/contexts/${enc(id)}/messages").messages

    suspend fun contextSizes(): Map<String, Long> = getDecoded("/api/context-sizes")

    // ---------- skills ----------

    suspend fun skills(): List<SkillInfo> = getDecoded("/api/skills")

    suspend fun skillDetail(id: String): SkillDetail = getDecoded("/api/skills/${enc(id)}/detail")

    suspend fun createSkill(body: CreateSkillBody): SkillDetail =
        postDecoded("/api/skills", encode(body))

    suspend fun updateSkill(id: String, body: SkillBody): SkillDetail {
        val text = rest.putJson("/api/skills/${enc(id)}", encode(body))
        return ServerJson.decodeFromString(text)
    }

    suspend fun deleteSkill(id: String) {
        rest.deleteJson("/api/skills/${enc(id)}")
    }

    // ---------- config ----------

    suspend fun config(): SystemConfig = getDecoded("/api/config")

    suspend fun saveConfig(body: UpdateConfigBody) {
        rest.putJson("/api/config", encode(body))
    }

    suspend fun providerModels(id: String): ProviderModelsResponse =
        getDecoded("/api/providers/${enc(id)}/models")

    // ---------- tools ----------

    suspend fun tools(): ToolGroupsResponse = getDecoded("/api/tools")

    /** POST /api/tools/refresh — принудительный перезапрос списка pi-инструментов; отдаёт свежие группы. */
    suspend fun refreshTools(): ToolGroupsResponse = postDecoded("/api/tools/refresh")

    // ---------- sessions ----------

    suspend fun sessions(): SessionsState = getDecoded("/api/sessions")

    suspend fun resetSessions(): ResetResult = postDecoded<ResetResult>("/api/sessions/reset")

    // ---------- files / previews (скачивание бинарных файлов; см. отчёт WP-1.2) ----------

    /** Скачивание файла из контекста (server/src/api/files.ts: GET /api/files — res.download). */
    suspend fun fileContent(ctxId: String, path: String): String =
        rest.getJson("/api/files${query(mapOf("ctx" to ctxId, "path" to path))}")

    /** Превью изображения (server/src/api/files.ts: GET /api/previews/:name — sendFile). */
    suspend fun preview(name: String): String =
        rest.getJson("/api/previews/${enc(name)}")

    /** Архив контекста (server/src/api/files.ts: GET /api/archive — res.download). */
    suspend fun archive(ctxId: String, file: String): String =
        rest.getJson("/api/archive${query(mapOf("ctx" to ctxId, "file" to file))}")

    // ---------- plans ----------

    /** Активный план контекста; null — нет активного плана или план не найден (server plans.ts). */
    suspend fun activePlan(ctxId: String): Plan? =
        getDecoded<ActivePlanResponse>("/api/contexts/${enc(ctxId)}/active-plan").plan

    suspend fun plans(ctxId: String): List<PlanSummary> =
        getDecoded<PlansListResponse>("/api/contexts/${enc(ctxId)}/plans").plans

    suspend fun createPlan(body: CreatePlanBody): Plan =
        postDecoded<CreatePlanResponse>("/api/plans", encode(body)).plan

    suspend fun updatePlan(ctxId: String, planId: String, body: UpdatePlanBody): Plan? {
        val text = rest.putJson(
            "/api/plans/${enc(planId)}${query(mapOf("ctxId" to ctxId))}",
            encode(body)
        )
        return ServerJson.decodeFromString<UpdatePlanResponse>(text).plan
    }

    suspend fun deletePlan(ctxId: String, planId: String) {
        rest.deleteJson("/api/plans/${enc(planId)}${query(mapOf("ctxId" to ctxId))}")
    }

    suspend fun setStepStatus(ctxId: String, planId: String, stepId: String, status: String) {
        rest.postJson(
            "/api/contexts/${enc(ctxId)}/plans/${enc(planId)}/steps/${enc(stepId)}/status",
            encode(StepStatusBody(status))
        )
    }

    // ---------- mistakes (скелет; полная проработка — фаза 6) ----------

    suspend fun mistakesSession(analyzedCtxId: String): MistakesSession =
        postDecoded<MistakesSession>(
            "/api/mistakes/sessions",
            encode(MistakesSessionRequest(analyzedCtxId))
        )

    // ---------- training (скелет; полная проработка — фаза 6) ----------

    suspend fun trainingSessions(): List<TrainingSessionDto> = getDecoded("/api/training/sessions")

    suspend fun createTrainingSession(agentId: String): TrainingCreatedResponse =
        postDecoded<TrainingCreatedResponse>("/api/training/sessions/${enc(agentId)}")

    suspend fun trainingSession(sessionId: String): TrainingSessionDto =
        getDecoded("/api/training/sessions/${enc(sessionId)}")

    suspend fun trainingSessionsForAgent(agentId: String): List<TrainingSessionDto> =
        getDecoded("/api/training/agents/${enc(agentId)}/sessions")

    suspend fun completeTrainingSession(sessionId: String) {
        rest.postJson("/api/training/sessions/${enc(sessionId)}/complete", null)
    }

    suspend fun renameTrainingSession(sessionId: String, name: String) {
        rest.putJson(
            "/api/training/sessions/${enc(sessionId)}/rename",
            encode(RenameTrainingBody(name))
        )
    }

    suspend fun deleteTrainingSession(sessionId: String) {
        rest.deleteJson("/api/training/sessions/${enc(sessionId)}")
    }
}
