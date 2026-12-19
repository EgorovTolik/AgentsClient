package soft.eac.agentsclient.data.repo

import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ServerMsg
import kotlinx.coroutines.flow.StateFlow

/**
 * Порт «стримера сообщений» для AppStateStore (конструктор принимает его, а не конкретную
 * [MessageStreamer]) — стор тестируется фейковым сайнком.
 * Зеркало интерфейса MessageStreamer из web/src/hooks/useMessageStreamer.ts.
 */
interface MessageSink {

    /**
     * Обработать одно стрим-событие. Фильтрацию по ctxId выполняет потребитель
     * (AppStateStore), здесь — только распаковка типа сообщения.
     * Acceptable типы: message / message_start / delta / thinking_delta / assistant_end;
     * прочие ServerMsg игнорируются.
     */
    fun handleStreamEvent(msg: ServerMsg)

    /** Полная замена истории (context_loaded / смена контекста); стрим сбрасывается. */
    fun replaceMessages(list: List<ChatMessage>)

    /** Объединённый список: подтверждённая история + активные пузыри стрима (порядок сохраняется). */
    val messages: StateFlow<List<ChatMessage>>
}
