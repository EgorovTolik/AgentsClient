package soft.eac.agentsclient.ui.mistakes

import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.MistakesSession
import soft.eac.agentsclient.data.model.ServerMsg

/**
 * Чистые хелперы экрана «Работа над ошибками» (WP-6.2; зеркала web MistakesPage.tsx +
 * hooks/useFlowManagerApi.ts). Без Compose/Android — тестируются на JVM.
 */

/** Агент «работы над ошибками» (server/src/api/mistakes.ts FLOW_MANAGER_AGENT_ID). */
const val FLOW_MANAGER_AGENT_ID = "flow-manager"

/** Заголовок экрана по умолчанию (web MistakesPage PageHeader title). */
const val MISTAKES_DEFAULT_TITLE = "Работа над ошибками"

/**
 * ctxId серверного события, значимого для фильтров экрана (зеркало ветки
 * `if (!("ctxId" in msg)) return` в useFlowManagerApi: message/message_start/delta/
 * thinking_delta/assistant_end/run_start/run_end/message_received). Null — событие без
 * ctxId или не из набора фильтров экрана.
 */
fun serverMsgCtxId(msg: ServerMsg): String? = when (msg) {
    is ServerMsg.MessageMsg -> msg.ctxId
    is ServerMsg.MessageStartMsg -> msg.ctxId
    is ServerMsg.DeltaMsg -> msg.ctxId
    is ServerMsg.ThinkingDeltaMsg -> msg.ctxId
    is ServerMsg.AssistantEndMsg -> msg.ctxId
    is ServerMsg.RunStartMsg -> msg.ctxId
    is ServerMsg.RunEndMsg -> msg.ctxId
    is ServerMsg.MessageReceivedMsg -> msg.ctxId
    else -> null
}

/**
 * Событие стрима сессии Mistakes (useFlowManagerApi switch: message/message_start/
 * delta/thinking_delta/assistant_end → handleStreamEvent) с ctxId == sessionCtxId.
 */
fun isMistakesStreamEvent(msg: ServerMsg, sessionCtxId: String): Boolean =
    when (msg) {
        is ServerMsg.MessageMsg -> msg.ctxId == sessionCtxId
        is ServerMsg.MessageStartMsg -> msg.ctxId == sessionCtxId
        is ServerMsg.DeltaMsg -> msg.ctxId == sessionCtxId
        is ServerMsg.ThinkingDeltaMsg -> msg.ctxId == sessionCtxId
        is ServerMsg.AssistantEndMsg -> msg.ctxId == sessionCtxId
        else -> false
    }

/**
 * Маппинг истории анализируемого контекста (MistakesPage.tsx: filter agentId !==
 * "flow-manager" + id `msg-${i+1}` + ts-фолбэк): сообщения flow-manager в историю
 * задачи не попадают. Часы инжектятся для детерминированных тестов.
 */
fun mapAnalyzedMessages(raw: List<ChatMessage>, nowMillis: () -> Long): List<ChatMessage> =
    raw.filter { it.agentId != FLOW_MANAGER_AGENT_ID }
        .mapIndexed { i, m -> m.copy(ts = m.ts.takeIf { it > 0 } ?: nowMillis(), id = "msg-${i + 1}") }

/**
 * Маппинг истории сессии Mistakes (useFlowManagerApi loadHistory: ВСЕ сообщения
 * относятся к flow-manager диалогу; id/ts — те же правила).
 */
fun mapSessionMessages(raw: List<ChatMessage>, nowMillis: () -> Long): List<ChatMessage> =
    raw.mapIndexed { i, m -> m.copy(ts = m.ts.takeIf { it > 0 } ?: nowMillis(), id = "msg-${i + 1}") }

/** Отображаемое имя сессии: name из ответа, пустое → дефолтный заголовок. */
fun mistakesSessionTitle(session: MistakesSession?): String =
    session?.name?.trim()?.takeIf { it.isNotEmpty() } ?: MISTAKES_DEFAULT_TITLE

/**
 * Статус сессии для подзаголовка — контракт 200/201 сервера
 * (server/src/api/mistakes.ts: found=true → 200 «существующая», иначе 201 «создана»).
 */
fun mistakesSessionStatusLabel(found: Boolean): String =
    if (found) "Сессия восстановлена" else "Сессия создана"
