@file:OptIn(ExperimentalSerializationApi::class)

package soft.eac.agentsclient.data.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonObject

// ============ Вспомогательные модели ============

/** Файл, прикреплённый к клиентскому сообщению (ws-types.ts: WsFileMeta). */
@Serializable
data class WsFile(
    val filename: String,
    val content: String
)

/** Роль сообщения в чате (web api.ts: Message["role"]). */
@Serializable
enum class ChatRole {
    @SerialName("user") USER,
    @SerialName("assistant") ASSISTANT,
    @SerialName("system") SYSTEM
}

/** Сообщение чата (web api.ts: Message; server context-store.ts: Message). */
@Serializable
data class ChatMessage(
    val role: ChatRole,
    val agentId: String? = null,
    val msgId: Int? = null,
    val text: String,
    val thinking: String? = null,
    val ts: Long,
    val id: String? = null,
    val streaming: Boolean? = null,
    val completed: Boolean? = null
)

/** Ссылка на файл задания или результата (web api.ts: FileRef; server context-store.ts: FileRef). */
@Serializable
data class FileRef(
    val path: String,
    val type: String, // "task" | "result"
    val title: String,
    val timestamp: Long
)

/** Передача управления между агентами (web api.ts: Handoff; server context-store.ts: Handoff). */
@Serializable
data class Handoff(
    val from: String,
    val to: String,
    val reason: String,
    val context: String? = null,
    val fileRef: FileRef? = null,
    val id: Int? = null,
    val ts: Long
)

/** Метаданные контекста чата (web api.ts: ContextMeta). */
@Serializable
data class ContextMeta(
    val id: String,
    val name: String,
    val createdAt: Long,
    val activeAgentId: String,
    val handoffs: List<Handoff> = emptyList(),
    val lastMessageAt: Long? = null,
    val skills: List<String>? = null,
    val recoveryCount: Int? = null,
    val activePlanId: String? = null
)

/** Информация об агенте (web api.ts: AgentInfo; ws-types.ts: AgentDef). */
@Serializable
data class AgentInfo(
    val id: String,
    val name: String,
    val description: String? = null
)

/** Информация о навыке (web api.ts: SkillInfo; ws-types.ts: SkillDef). */
@Serializable
data class SkillInfo(
    val id: String,
    val name: String,
    val description: String? = null,
    val autoApply: Boolean? = null
)

/** Активная сессия запуска (ws-types.ts: ActiveSession; web api.ts: run_state[actives]). */
@Serializable
data class RunActive(
    val ctxId: String,
    val agentId: String
)

/** Состояние архивации контекста (ws-types.ts: ArchiveState). */
@Serializable
enum class ArchiveState {
    @SerialName("queued") QUEUED,
    @SerialName("preparing") PREPARING,
    @SerialName("ready") READY,
    @SerialName("error") ERROR
}

// ============ Клиент → сервер ============

/** Любое сообщение от клиента к серверу (ws-types.ts: ClientToServerMessage). */
@Serializable
@JsonClassDiscriminator("type")
sealed interface CliMsg {
    /** type: "list_contexts" — получить список контекстов. */
    @Serializable
    @SerialName("list_contexts")
    data object ListContexts : CliMsg

    /** type: "create_context" — создать новый контекст. */
    @Serializable
    @SerialName("create_context")
    data class CreateContext(
        val name: String? = null
    ) : CliMsg

    /** type: "delete_context" — удалить контекст. */
    @Serializable
    @SerialName("delete_context")
    data class DeleteContext(
        val ctxId: String
    ) : CliMsg

    /** type: "load_context" — загрузить контекст в память клиента. */
    @Serializable
    @SerialName("load_context")
    data class LoadContext(
        val ctxId: String
    ) : CliMsg

    /** type: "rename_context" — переименовать контекст. */
    @Serializable
    @SerialName("rename_context")
    data class RenameContext(
        val ctxId: String,
        val name: String? = null
    ) : CliMsg

    /** type: "truncate_history" — обрезать историю с индекса fromIndex. */
    @Serializable
    @SerialName("truncate_history")
    data class TruncateHistory(
        val ctxId: String,
        val fromIndex: Int? = null
    ) : CliMsg

    /** type: "message" — отправить сообщение в контекст. */
    @Serializable
    @SerialName("message")
    data class Message(
        val ctxId: String,
        val text: String,
        val files: List<WsFile>? = null
    ) : CliMsg

    /** type: "prepare_archive" — подготовить архив контекста. */
    @Serializable
    @SerialName("prepare_archive")
    data class PrepareArchive(
        val ctxId: String
    ) : CliMsg

    /** type: "abort" — прервать текущий запуск (или все). */
    @Serializable
    @SerialName("abort")
    data class Abort(
        val ctxId: String? = null
    ) : CliMsg

    /** type: "cancel_handoff" — отменить pending handoff. */
    @Serializable
    @SerialName("cancel_handoff")
    data class CancelHandoff(
        val ctxId: String
    ) : CliMsg

    /** type: "apply_skills" — применить навыки к контексту/агенту. */
    @Serializable
    @SerialName("apply_skills")
    data class ApplySkills(
        val ctxId: String? = null,
        val skills: List<String>
    ) : CliMsg
}

// ============ Сервер → клиент ============

/** Любое сообщение от сервера к клиенту (ws-types.ts: ServerToClientMessage). */
@Serializable
@JsonClassDiscriminator("type")
sealed interface ServerMsg {
    /** type: "agents" — список агентов (ws-types.ts: WsMsgAgents). */
    @Serializable
    @SerialName("agents")
    data class AgentsMsg(
        val agents: List<AgentInfo>
    ) : ServerMsg

    /** type: "skills" — список навыков (ws-types.ts: WsMsgSkills). */
    @Serializable
    @SerialName("skills")
    data class SkillsMsg(
        val skills: List<SkillInfo>
    ) : ServerMsg

    /** type: "contexts" — список контекстов (ws-types.ts: WsMsgContexts; web api.ts: contexts). */
    @Serializable
    @SerialName("contexts")
    data class ContextsMsg(
        val contexts: List<ContextMeta>
    ) : ServerMsg

    /**
     * origin события context_created (ws-types.ts: WsMsgContextCreated.origin):
     * LOCAL — соединение-создатель (prepend + switch), REMOTE — другой клиент
     * (только идемпотентный prepend). null трактуется как LOCAL (back-compat).
     */
    @Serializable
    enum class ContextCreatedOrigin {
        @SerialName("local") LOCAL,
        @SerialName("remote") REMOTE
    }

    /** type: "context_created" — новый контекст создан (ws-types.ts: WsMsgContextCreated). */
    @Serializable
    @SerialName("context_created")
    data class ContextCreatedMsg(
        val context: ContextMeta,
        val origin: ContextCreatedOrigin? = null
    ) : ServerMsg

    /** type: "context_loaded" — контекст загружен, содержит сообщения (ws-types.ts: WsMsgContextLoaded). */
    @Serializable
    @SerialName("context_loaded")
    data class ContextLoadedMsg(
        val context: ContextMeta? = null,
        val messages: List<ChatMessage>
    ) : ServerMsg

    /** type: "context_deleted" — контекст удалён (ws-types.ts: WsMsgContextDeleted). */
    @Serializable
    @SerialName("context_deleted")
    data class ContextDeletedMsg(
        val ctxId: String
    ) : ServerMsg

    /** type: "context_renamed" — контекст переименован (ws-types.ts: WsMsgContextRenamed). */
    @Serializable
    @SerialName("context_renamed")
    data class ContextRenamedMsg(
        val ctxId: String,
        val name: String
    ) : ServerMsg

    /** type: "history_truncated" — история обрезана (ws-types.ts: WsMsgHistoryTruncated). */
    @Serializable
    @SerialName("history_truncated")
    data class HistoryTruncatedMsg(
        val ctxId: String
    ) : ServerMsg

    /** type: "message_received" — сообщение принято сервером (ws-types.ts: WsMsgMessageReceived). */
    @Serializable
    @SerialName("message_received")
    data class MessageReceivedMsg(
        val ctxId: String
    ) : ServerMsg

    /** type: "message" — новое системное/обычное сообщение (ws-types.ts: WsMsgSystemMessage). */
    @Serializable
    @SerialName("message")
    data class MessageMsg(
        val ctxId: String,
        val message: ChatMessage
    ) : ServerMsg

    /** type: "delta" — дельта текста ответа (ws-types.ts: WsMsgDelta). */
    @Serializable
    @SerialName("delta")
    data class DeltaMsg(
        val ctxId: String,
        val agentId: String,
        val msgId: Int,
        val text: String
    ) : ServerMsg

    /** type: "thinking_delta" — дельта thinking-блоков (ws-types.ts: WsMsgThinkingDelta). */
    @Serializable
    @SerialName("thinking_delta")
    data class ThinkingDeltaMsg(
        val ctxId: String,
        val agentId: String,
        val msgId: Int,
        val text: String
    ) : ServerMsg

    /** type: "message_start" — начало стрима сообщения (ws-types.ts: WsMsgMessageStart). */
    @Serializable
    @SerialName("message_start")
    data class MessageStartMsg(
        val ctxId: String,
        val agentId: String,
        val msgId: Int
    ) : ServerMsg

    /** type: "assistant_end" — конец ответа ассистента (ws-types.ts: WsMsgAssistantEnd). */
    @Serializable
    @SerialName("assistant_end")
    data class AssistantEndMsg(
        val ctxId: String,
        val agentId: String,
        val msgId: Int,
        val text: String,
        val thinking: String? = null
    ) : ServerMsg

    /** type: "run_start" — запуск цепочки/агента (ws-types.ts: WsMsgRunStart). */
    @Serializable
    @SerialName("run_start")
    data class RunStartMsg(
        val ctxId: String,
        val agentId: String
    ) : ServerMsg

    /** type: "run_end" — завершение запуска (ws-types.ts: WsMsgRunEnd). */
    @Serializable
    @SerialName("run_end")
    data class RunEndMsg(
        val ctxId: String,
        val agentId: String
    ) : ServerMsg

    /** type: "queued" — сообщение в очереди (ws-types.ts: WsMsgQueued). */
    @Serializable
    @SerialName("queued")
    data class QueuedMsg(
        val ctxId: String,
        val count: Int
    ) : ServerMsg

    /** type: "run_state" — список активных сессий (ws-types.ts: WsMsgRunState). */
    @Serializable
    @SerialName("run_state")
    data class RunStateMsg(
        val actives: List<RunActive>
    ) : ServerMsg

    /** type: "handoff" — передача управления агенту (ws-types.ts: WsMsgHandoff; web api.ts: handoff). */
    @Serializable
    @SerialName("handoff")
    data class HandoffMsg(
        val ctxId: String,
        val handoff: Handoff
    ) : ServerMsg

    /** type: "handoff_pending" — handoff запланирован, ждёт подтверждения (ws-types.ts: WsMsgHandoffPending). */
    @Serializable
    @SerialName("handoff_pending")
    data class HandoffPendingMsg(
        val ctxId: String,
        val handoff: Handoff
    ) : ServerMsg

    /** type: "handoff_cancelled" — handoff отменён (ws-types.ts: WsMsgHandoffCancelled). */
    @Serializable
    @SerialName("handoff_cancelled")
    data class HandoffCancelledMsg(
        val ctxId: String
    ) : ServerMsg

    /** type: "agent_wait_cancelled" — ожидание мьютекса агента отменено (ws-types.ts: WsMsgAgentWaitCancelled). */
    @Serializable
    @SerialName("agent_wait_cancelled")
    data class AgentWaitCancelledMsg(
        val ctxId: String,
        val agentId: String
    ) : ServerMsg

    /** type: "chain_waiting" — контекст ждёт цепочку (ws-types.ts: WsMsgChainWaiting). */
    @Serializable
    @SerialName("chain_waiting")
    data class ChainWaitingMsg(
        val ctxId: String,
        val agentId: String
    ) : ServerMsg

    /** type: "ask_user" — агент задаёт вопрос пользователю (ws-types.ts: WsMsgAskUser). */
    @Serializable
    @SerialName("ask_user")
    data class AskUserMsg(
        val ctxId: String,
        val agentId: String,
        val question: String
    ) : ServerMsg

    /** type: "agent_notification" — уведомление агента (ws-types.ts: WsMsgAgentNotification). */
    @Serializable
    @SerialName("agent_notification")
    data class AgentNotificationMsg(
        val ctxId: String,
        val message: String,
        val sticky: Boolean? = null
    ) : ServerMsg

    /** type: "archive_status" — статус архивации (ws-types.ts: WsMsgArchiveStatus). */
    @Serializable
    @SerialName("archive_status")
    data class ArchiveStatusMsg(
        val ctxId: String,
        val state: ArchiveState,
        val url: String? = null,
        val error: String? = null
    ) : ServerMsg

    /** type: "training_session_reopened" — обучающая сессия переоткрыта (ws-types.ts: WsMsgTrainingSessionReopened). */
    @Serializable
    @SerialName("training_session_reopened")
    data class TrainingSessionReopenedMsg(
        val sessionId: String
    ) : ServerMsg

    /** type: "system_notice" — системное уведомление (ws-types.ts: WsMsgSystemNotice). */
    @Serializable
    @SerialName("system_notice")
    data class SystemNoticeMsg(
        val text: String
    ) : ServerMsg

    /** type: "image" — изображение из контекста (ws-types.ts: WsMsgImage). */
    @Serializable
    @SerialName("image")
    data class ImageMsg(
        val ctxId: String,
        val filename: String,
        val url: String
    ) : ServerMsg

    /** type: "recovery_started" — начало восстановления цепочки (ws-types.ts: WsMsgRecoveryStarted). */
    @Serializable
    @SerialName("recovery_started")
    data class RecoveryStartedMsg(
        val ctxId: String,
        val brokenAgent: String,
        val attempt: Int,
        val maxAttempts: Int
    ) : ServerMsg

    /** type: "recovery_decision" — решение о восстановлении (ws-types.ts: WsMsgRecoveryDecision; web api.ts: recovery_decision). */
    @Serializable
    @SerialName("recovery_decision")
    data class RecoveryDecisionMsg(
        val ctxId: String,
        val decision: String,
        val targetAgent: String? = null,
        val reason: String? = null
    ) : ServerMsg

    /** type: "recovery_completed" — восстановление завершено (ws-types.ts: WsMsgRecoveryCompleted). */
    @Serializable
    @SerialName("recovery_completed")
    data class RecoveryCompletedMsg(
        val ctxId: String,
        val success: Boolean,
        val count: Int,
        val reason: String? = null
    ) : ServerMsg

    /** type: "plan_created" — план создан (ws-types.ts: WsMsgPlanCreated). */
    @Serializable
    @SerialName("plan_created")
    data class PlanCreatedMsg(
        val ctxId: String,
        val planId: String
    ) : ServerMsg

    /** type: "plan_updated" — план обновлён (ws-types.ts: WsMsgPlanUpdated). */
    @Serializable
    @SerialName("plan_updated")
    data class PlanUpdatedMsg(
        val ctxId: String,
        val planId: String
    ) : ServerMsg

    /** type: "plan_deleted" — план удалён (ws-types.ts: WsMsgPlanDeleted). */
    @Serializable
    @SerialName("plan_deleted")
    data class PlanDeletedMsg(
        val ctxId: String,
        val planId: String? = null
    ) : ServerMsg

    /** type: "error" — ошибка сервера (ws-types.ts: WsMsgError; web api.ts: error). */
    @Serializable
    @SerialName("error")
    data class ErrorMsg(
        val message: String,
        val ctxId: String? = null,
        val error: JsonObject? = null
    ) : ServerMsg

    /** type: "skills_applied" — навыки применены (ws-types.ts: WsMsgSkillsApplied). */
    @Serializable
    @SerialName("skills_applied")
    data class SkillsAppliedMsg(
        val ctxId: String,
        val skills: List<String>
    ) : ServerMsg
}
