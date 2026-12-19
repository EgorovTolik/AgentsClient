package soft.eac.agentsclient.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.ConnStatus
import soft.eac.agentsclient.data.net.WsClient

/** Состояние WS-соединения в домене (зеркало data/net ConnStatus без зависимости UI-слоя). */
enum class WsConnState { CONNECTING, CONNECTED, DISCONNECTED }

/** Результат отправки через порт (зеркало SendResult из web api.ts). */
data class WsSendResult(val delivered: Boolean, val evictedOlder: Boolean = false)

/**
 * Минимальный WS-порт для AppViewModel (domain не зависит от data/net напрямую):
 * отправка клиентских сообщений, состояние соединения и входящий поток серверных событий.
 * Продакшен-реализация — [WsClientBridge] (мост к data/net WsClient), создаётся фабрикой в AppRoot.
 */
interface WsClientPort {

    /** Отправить сообщение клиент → сервер (outbox внутри WsClient при офлайне). */
    fun send(msg: CliMsg): WsSendResult

    /** Текущее состояние соединения. */
    val connection: StateFlow<WsConnState>

    /** Декодированные серверные сообщения (вход store.onWsMessage). */
    val incoming: SharedFlow<ServerMsg>

    /** События успешного (ре)коннекта — ресинк store.onReconnect(). */
    val reconnectEvents: SharedFlow<Unit>
}

/**
 * Мост domain-порта к data/net [WsClient]: прокидывает incoming как есть, а колбэк
 * onReconnect сокета превращает в [reconnectEvents]; статус картыруется в доменный enum.
 */
class WsClientBridge(
    private val ws: WsClient,
    scope: CoroutineScope,
) : WsClientPort {

    private val _connection = MutableStateFlow(WsConnState.CONNECTING)
    override val connection: StateFlow<WsConnState> = _connection.asStateFlow()

    private val _reconnectEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    override val reconnectEvents: SharedFlow<Unit> = _reconnectEvents.asSharedFlow()

    override val incoming: SharedFlow<ServerMsg> get() = ws.incoming

    init {
        // WsClient зовёт единственный колбэк после каждого onOpen — превращаем в поток.
        ws.onReconnect = { _reconnectEvents.tryEmit(Unit) }
        scope.launch { ws.status.collect { _connection.value = it.toDomain() } }
    }

    override fun send(msg: CliMsg): WsSendResult {
        val r = ws.send(msg)
        return WsSendResult(delivered = r.delivered, evictedOlder = r.evictedOlder)
    }

    /** Остановить сокет и цикл реконнекта (вызывается при уничтожении графа VM). */
    fun close() = ws.close()
}

private fun ConnStatus.toDomain(): WsConnState = when (this) {
    ConnStatus.CONNECTED -> WsConnState.CONNECTED
    ConnStatus.CONNECTING -> WsConnState.CONNECTING
    ConnStatus.DISCONNECTED -> WsConnState.DISCONNECTED
}
