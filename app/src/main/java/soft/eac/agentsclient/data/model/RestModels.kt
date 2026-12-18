package soft.eac.agentsclient.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// ============ Планы (REST) ============

/** Статус плана целиком (web api.ts: Plan["status"]). */
@Serializable
enum class PlanStatus {
    @SerialName("planning") PLANNING,
    @SerialName("approved") APPROVED,
    @SerialName("executing") EXECUTING,
    @SerialName("completed") COMPLETED,
    @SerialName("archived") ARCHIVED
}

/** Статус шага плана (web api.ts: PlanStep["status"]). */
@Serializable
enum class StepStatus {
    @SerialName("pending") PENDING,
    @SerialName("in_progress") IN_PROGRESS,
    @SerialName("done") DONE,
    @SerialName("blocked") BLOCKED
}

/** Ссылка на файл задачи/результата внутри шага плана (web api.ts: taskFiles/resultsFiles). */
@Serializable
data class PlanFileRef(
    val file: String,
    val timestamp: Long
)

/** Шаг плана; может содержать вложенный подплан (рекурсивная модель, web api.ts: PlanStep). */
@Serializable
data class PlanStep(
    val id: String,
    val task: String,
    val file: String? = null,
    val taskFiles: List<PlanFileRef>? = null,
    val resultsFiles: List<PlanFileRef>? = null,
    val planFile: String? = null,
    val status: StepStatus,
    val steps: List<PlanStep>? = null,
    val plan: Plan? = null
)

/** План исполнения (web api.ts: Plan). */
@Serializable
data class Plan(
    val id: String,
    val title: String,
    val description: String? = null,
    val createdBy: String,
    val createdAt: Long,
    val status: PlanStatus,
    val steps: List<PlanStep>
)

/** Прогресс плана (web api.ts: PlanProgress). */
@Serializable
data class PlanProgress(
    val done: Int,
    val total: Int,
    val percent: Double,
    val status: PlanStatus
)

// ============ Ошибки API ============

/** Тело ошибки REST-ответа (server error-types.ts: ErrorObject). */
@Serializable
data class ApiErrorBody(
    val code: String? = null,
    val message: String,
    val details: JsonObject? = null
)
