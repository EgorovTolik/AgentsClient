package soft.eac.agentsclient.data.model

import kotlinx.serialization.Serializable

// ============ DTO REST-ответов multiagents (WP-1.2) ============
// Источники — server/src/api/*.ts и server/src/api-types.ts (READ-ONLY референс).
// Все поля опциональны там, где сервер может опустить их или отдать null;
// ignoreUnknownKeys в ServerJson — новые серверные поля не ломают парсинг.

/** Markdown-файл агента/навыка (server utils.ts: readMarkdownDir → {filename, content}). */
@Serializable
data class MdFile(
    val filename: String,
    val content: String
)

/** GET /api/agents/:id/detail — детали агента (server/src/api/agents.ts). */
@Serializable
data class AgentDetail(
    val id: String,
    val name: String,
    val description: String = "",
    val disabledTools: List<String> = emptyList(),
    val model: String? = null,
    val thinkingLevel: String? = null,
    val forgetSessionAfterStep: Boolean = false,
    val systemPrompt: String = "",
    val rules: List<MdFile> = emptyList(),
    val skills: List<MdFile> = emptyList()
)

/** Тело PUT /api/agents/:id (server/src/api/agents.ts: UpdateAgentBody; merge-семантика). */
@Serializable
data class UpdateAgentBody(
    val name: String? = null,
    val description: String? = null,
    val disabledTools: List<String>? = null,
    val model: String? = null,
    val thinkingLevel: String? = null,
    val forgetSessionAfterStep: Boolean? = null,
    val systemPrompt: String? = null,
    val rules: List<MdFile>? = null,
    val skills: List<MdFile>? = null
)

/** GET /api/contexts/:id — метаданные контекста (server/src/api/contexts.ts). */
@Serializable
data class ContextInfo(
    val id: String,
    val name: String,
    val createdAt: Long
)

/** GET /api/contexts/:id/messages → { messages: [...] } (server/src/api/contexts.ts). */
@Serializable
data class ContextMessagesResponse(
    val messages: List<ChatMessage> = emptyList()
)

/** GET /api/skills/:id/detail — детали навыка (server/src/api/skills.ts; SkillDef). */
@Serializable
data class SkillDetail(
    val id: String,
    val name: String,
    val description: String? = null,
    val autoApply: Boolean? = null,
    val body: String = "",
    val files: List<MdFile>? = null
)

/** Тело POST /api/skills и PUT /api/skills/:id (server/src/api/skills.ts: SkillBody). */
@Serializable
data class SkillBody(
    val name: String? = null,
    val description: String? = null,
    val autoApply: Boolean? = null,
    val body: String? = null,
    val files: List<MdFile>? = null
)

/** Создание навыка: тело {id?, name, ...} (server/src/api/skills.ts: createSkillBody). */
@Serializable
data class CreateSkillBody(
    val id: String? = null,
    val name: String? = null,
    val description: String? = null,
    val autoApply: Boolean? = null,
    val body: String? = null,
    val files: List<MdFile>? = null
)

/** Провайдер в config.json (server/src/api/config.ts: ProviderCfg; api-types.ts: ProjectConfig). */
@Serializable
data class ProviderCfg(
    val url: String? = null,
    val apiKey: String? = null
)

/** GET /api/config — конфигурация проекта (server/src/api/config.ts; ключи маскированы "***"). */
@Serializable
data class SystemConfig(
    val model: String? = null,
    val port: Int? = null,
    val providers: Map<String, ProviderCfg> = emptyMap(),
    val maxHandoffs: Int? = null,
    val maxRecoveries: Int? = null,
    val stallTimeoutMs: Long? = null,
    val maxUploadSizeMb: Double? = null,
    val recoveryMode: String? = null,
    val authToken: String? = null
)

/** Тело PUT /api/config (server/src/api/config.ts: UpdateConfigBody; merge-семантика). */
@Serializable
data class UpdateConfigBody(
    val model: String? = null,
    val port: Int? = null,
    val providers: Map<String, ProviderCfg>? = null,
    val maxHandoffs: Int? = null,
    val maxRecoveries: Int? = null,
    val stallTimeoutMs: Long? = null,
    val maxUploadSizeMb: Double? = null,
    val recoveryMode: String? = null,
    val authToken: String? = null
)

/** GET /api/providers/:id/models — модели провайдера (server/src/api/providers.ts). */
@Serializable
data class ProviderModelsResponse(
    val models: List<String> = emptyList(),
    val cached: Boolean = false,
    val stale: Boolean? = null,
    val fetchedAt: Long? = null,
    val error: String? = null
)

/** Один инструмент внутри группы инструментов pi (server/src/api/tools.ts; api-types.ts: ToolsGroupsResponse). */
@Serializable
data class ToolNameRef(
    val name: String,
    val description: String? = null
)

/**
 * Группа инструментов pi (runner.ts groupPiTools: { id, title, tools }).
 * WP-4.1: модель исправлена с `name` на серверный контракт — GET /api/tools отдаёт
 * группы с ключами id/title (группирует runner.groupPiTools: builtin/mcp/gitlab/subagents/other).
 */
@Serializable
data class ToolGroup(
    val id: String,
    val title: String,
    val tools: List<ToolNameRef> = emptyList()
)

/** GET /api/tools → { groups, fetchedAt } (server/src/api/tools.ts). */
@Serializable
data class ToolGroupsResponse(
    val groups: List<ToolGroup> = emptyList(),
    val fetchedAt: Long? = null
)

/** GET /api/sessions — статус сессий (server/src/api/sessions.ts). */
@Serializable
data class SessionsState(
    val busy: Boolean = false,
    val active: List<RunActive> = emptyList()
)

/** POST /api/sessions/reset → { ok, sessions } (server/src/api/sessions.ts). */
@Serializable
data class ResetResult(
    val ok: Boolean = false,
    val sessions: Int = 0
)

/** Элемент списка планов (server/src/plan-service.d.ts; plan-manager.d.ts: PlanItem). */
@Serializable
data class PlanSummary(
    val id: String,
    val title: String,
    val description: String? = null,
    val createdBy: String? = null,
    val createdAt: Long = 0,
    val status: String? = null
)

/** GET /api/contexts/:ctxId/plans → { plans: [...] } (server/src/api/plans.ts). */
@Serializable
data class PlansListResponse(
    val plans: List<PlanSummary> = emptyList()
)

/** GET /api/contexts/:ctxId/active-plan (server/src/api/plans.ts): { planId: null } или { planId, plan }. */
@Serializable
data class ActivePlanResponse(
    val planId: String? = null,
    val plan: Plan? = null
)

/** POST /api/plans → { plan } (server/src/api/plans.ts; ответ 201). */
@Serializable
data class CreatePlanResponse(
    val plan: Plan
)

/** Тело PUT /api/plans/:planId (server/src/api/plans.ts: PutPlanBody). */
@Serializable
data class StepStatusUpdate(
    val stepId: String,
    val status: String
)

/** Тело addStep в PUT /api/plans/:planId. */
@Serializable
data class AddStepBody(
    val task: String,
    val index: Int? = null
)

/** Тело PUT /api/plans/:planId (merge-семантика сервера). */
@Serializable
data class UpdatePlanBody(
    val title: String? = null,
    val description: String? = null,
    val status: String? = null,
    val statusUpdates: List<StepStatusUpdate>? = null,
    val addStep: AddStepBody? = null,
    val removeStep: List<String>? = null
)

/** POST /api/plans — тело создания плана (server/src/api/plans.ts). */
@Serializable
data class CreatePlanBody(
    val ctxId: String,
    val title: String,
    val description: String? = null,
    val createdBy: String? = null
)

/** PUT /api/plans/:planId → { ok, plan, addedStepId } (server/src/api/plans.ts). */
@Serializable
data class UpdatePlanResponse(
    val ok: Boolean = false,
    val plan: Plan? = null,
    val addedStepId: String? = null
)

/** Тело POST .../steps/:stepId/status (server/src/api/plans.ts). */
@Serializable
data class StepStatusBody(
    val status: String
)

/** POST /api/mistakes/sessions — тело (server/src/api/mistakes.ts). */
@Serializable
data class MistakesSessionRequest(
    val analyzedCtxId: String
)

/** Ответ POST /api/mistakes/sessions (server/src/api/mistakes.ts: MistakesSessionResult). */
@Serializable
data class MistakesSession(
    val id: String,
    val name: String,
    val analyzedCtxId: String,
    val activeAgentId: String,
    val found: Boolean = false
)

/** GET /api/training/sessions и /api/training/agents/:agentId/sessions → список (server/src/api/training.ts). */
@Serializable
data class TrainingSessionDto(
    val id: String,
    val name: String,
    val createdAt: Long = 0,
    val agentId: String? = null,
    val completed: Boolean = false
)

/** POST /api/training/sessions/:agentId → { id, name } (201; server/src/api/training.ts). */
@Serializable
data class TrainingCreatedResponse(
    val id: String,
    val name: String
)

/** POST .../complete → { ok: true } (server/src/api/training.ts). */
@Serializable
data class SuccessResponse(
    val ok: Boolean = false
)

/** PUT .../rename → { ok, id, name } (server/src/api/training.ts). */
@Serializable
data class RenameTrainingResponse(
    val ok: Boolean = false,
    val id: String? = null,
    val name: String? = null
)

/** Тело PUT .../rename (server/src/api/training.ts: RenameContextBody). */
@Serializable
data class RenameTrainingBody(
    val name: String
)
