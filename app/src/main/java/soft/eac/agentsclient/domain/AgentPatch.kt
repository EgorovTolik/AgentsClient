package soft.eac.agentsclient.domain

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import soft.eac.agentsclient.data.model.AgentDetail
import soft.eac.agentsclient.data.model.MdFile
import soft.eac.agentsclient.data.model.ServerJson

/**
 * Состояние формы редактора агента (#/agents, WP-4.1; зеркало web/src/AgentEditor.tsx).
 *
 * Модель «original + текущие значения»: [from] снапшотит загруженный AgentDetail, все правки
 * живут в полях формы; dirty/patch вычисляются сравнением с исходным detail
 * (AgentPatchBuilder), как isDirty("field") в AgentEditor.tsx. Для model/thinkingLevel пустая
 * строка означает «сброшено» (веб-селект: `value || null` → серверу уходит явный null).
 */
data class AgentFormState(
    val id: String,
    val name: String,
    val description: String,
    /** Пусто/пробелы = сброс model → JsonNull в патче (зеркало select «(глобальная)»). */
    val model: String = "",
    /** "" = «(по умолчанию)» → сброс; иначе одно из [THINKING_LEVELS]. */
    val thinkingLevel: String = "",
    val forgetSessionAfterStep: Boolean = false,
    val systemPrompt: String = "",
    val disabledTools: List<String> = emptyList(),
    val rules: List<MdFile> = emptyList(),
    val skills: List<MdFile> = emptyList(),
) {
    companion object {
        /**
         * Допустимые thinking-levels — зеркалируют опции селекта AgentEditor.tsx
         * (web: ["off", "minimal", "low", "medium", "high", "xhigh"]; «max» в вебе/сервере нет).
         */
        val THINKING_LEVELS = listOf("off", "minimal", "low", "medium", "high", "xhigh")

        fun from(detail: AgentDetail): AgentFormState = AgentFormState(
            id = detail.id,
            name = detail.name,
            description = detail.description,
            model = detail.model ?: "",
            thinkingLevel = detail.thinkingLevel ?: "",
            forgetSessionAfterStep = detail.forgetSessionAfterStep,
            systemPrompt = detail.systemPrompt,
            disabledTools = detail.disabledTools,
            rules = detail.rules,
            skills = detail.skills,
        )
    }

    /** Полный AgentDetail из формы (для rebaseline после успешного PUT: original := toDetail()). */
    fun toDetail(): AgentDetail = AgentDetail(
        id = id,
        name = name,
        description = description,
        disabledTools = disabledTools,
        model = model.trim().ifBlank { null },
        thinkingLevel = thinkingLevel.trim().ifBlank { null },
        forgetSessionAfterStep = forgetSessionAfterStep,
        systemPrompt = systemPrompt,
        rules = rules,
        skills = skills,
    )
}

/**
 * Dirty-diff формы агента → JsonObject-патч PUT /api/agents/:id (web merge-семантика
 * server/src/api/agents.ts: мержатся только присланные поля; `model/thinkingLevel: null` — сброс).
 *
 * Почему патч, а не typed UpdateAgentBody: encode() в Api.kt рекурсивно опускает null-поля
 * (Known issue #1), поэтому явный сброс через тело-класс не проходит; [build] кладёт JsonNull
 * точечно, а неизменённые поля в патч не попадают вовсе (web шлёт весь объект — итоговое
 * состояние сервера эквивалентно, т.к. merge no-op при равных значениях).
 */
object AgentPatchBuilder {

    /** true, если хотя бы одно поле формы отличается от загруженного detail (web anyDirty). */
    fun isDirty(form: AgentFormState, original: AgentDetail): Boolean =
        build(form, original).isNotEmpty()

    /**
     * Патч «только изменённые поля»: name/description/systemPrompt/disabledTools/rules/skills
     * — при неравенстве со original; model/thinkingLevel — при изменении нормализованного
     * значения (blank → JsonNull); forgetSessionAfterStep — булев diff. Без изменений → {}.
     */
    fun build(form: AgentFormState, original: AgentDetail): JsonObject {
        val patch = mutableMapOf<String, JsonElement>()

        if (form.name != original.name) patch["name"] = JsonPrimitive(form.name)
        if (form.description != original.description) patch["description"] = JsonPrimitive(form.description)

        // Нормализация как у сервера (agents.ts: string.trim() → set; blank/undefined → delete):
        // сравниваем trimmed-значения, чтобы «x» vs «x » не считалось изменением.
        val modelNow = form.model.trim().ifBlank { null }
        if (modelNow != original.model?.trim()?.ifBlank { null }) {
            patch["model"] = modelNow?.let { JsonPrimitive(it) } ?: JsonNull
        }
        val levelNow = form.thinkingLevel.trim().ifBlank { null }
        if (levelNow != original.thinkingLevel?.trim()?.ifBlank { null }) {
            patch["thinkingLevel"] = levelNow?.let { JsonPrimitive(it) } ?: JsonNull
        }

        if (form.forgetSessionAfterStep != original.forgetSessionAfterStep) {
            patch["forgetSessionAfterStep"] = JsonPrimitive(form.forgetSessionAfterStep)
        }
        if (form.systemPrompt != original.systemPrompt) {
            patch["systemPrompt"] = JsonPrimitive(form.systemPrompt)
        }

        // Списки отправляются целиком при любом изменении (syncMarkdownDir затирает директорию).
        if (form.disabledTools != original.disabledTools) {
            patch["disabledTools"] = ServerJson.encodeToJsonElement(form.disabledTools)
        }
        if (form.rules != original.rules) {
            patch["rules"] = ServerJson.encodeToJsonElement(form.rules)
        }
        if (form.skills != original.skills) {
            patch["skills"] = ServerJson.encodeToJsonElement(form.skills)
        }

        return JsonObject(patch)
    }
}
