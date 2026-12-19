package soft.eac.agentsclient.data.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.model.ServerJson
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Состояние WS-соединения с сервером. */
enum class ConnStatus { CONNECTED, CONNECTING, DISCONNECTED }

/**
 * Результат отправки (зеркало SendResult из web api.ts):
 * - delivered=true — сокет открыт, сообщение отправлено сейчас;
 * - delivered=false, evictedOlder=false — закешировано в outbox, уйдёт при реконнекте;
 * - delivered=false, evictedOlder=true — закешировано, НО из переполненного outbox
 *   вытеснено самое СТАРОЕ сообщение (текущее всё равно в очереди).
 */
data class SendResult(val delivered: Boolean, val evictedOlder: Boolean)

private const val RECONNECT_BASE_MS = 1000L
private const val RECONNECT_MAX_MS = 30_000L

/**
 * Чистая функция backoff реконнекта (web api.ts: nextReconnectDelayMs):
 * 1s → 2s → 4s → … → 30s, дальше не растёт. Вынесена top-level для JVM-тестов.
 *
 * @param attempt номер неудачной попытки подряд (0 — первая задержка 1000 мс).
 */
fun nextReconnectDelayMs(attempt: Int): Long {
    // shift ограничиваем, чтобы избежать переполнения при больших attempt.
    val scaled = RECONNECT_BASE_MS shl attempt.coerceIn(0, 30)
    return if (scaled <= 0) RECONNECT_MAX_MS else scaled.coerceAtMost(RECONNECT_MAX_MS)
}

/**
 * Чистая машина состояний «close-before-open эпизодов» (web api.ts iter4 #3,
 * streak-based rebootstrap): счётчик эпизодов подряд, в которых сокет закрылся
 * ДО onOpen; при двух+ подряд и живом токене — один reauth (re-bootstrap)
 * за эпизод. Успешный onOpen сбрасывает streak И взводит reauth-право заново —
 * иначе вторая ротация токена за сессию клинила бы реконнект до ручного reload.
 *
 * Тестируется на JVM (ReauthEpisodeTest); WsClient дёргает только recordOpen /
 * recordCloseBeforeOpen из OkHttp-колбэков под своим замком.
 */
class ReauthEpisodes(private val threshold: Int = 2) {
    private var streak = 0
    private var reauthDone = false

    /** Успешный onOpen: streak=0, reauth-право взведено заново. */
    fun recordOpen() {
        streak = 0
        reauthDone = false
    }

    /**
     * Эпизод завершился close/failure без предшествующего onOpen.
     * @param hasLiveToken токен не пуст (web: currentAuthToken()) — при auth-off
     *   rebootstrap смысла не имеет.
     * @return true — ровно один раз за эпизод при streak ≥ [threshold]:
     *   пора делать reauth-bootstrap (инвалидация+перехват токена).
     */
    fun recordCloseBeforeOpen(hasLiveToken: Boolean): Boolean {
        streak += 1
        if (streak >= threshold && !reauthDone && hasLiveToken) {
            reauthDone = true
            return true
        }
        return false
    }
}

/** Результат одного эпизода сокета: пауза до следующей попытки + признак suspect-токена. */
internal data class EpisodeResult(val delayMs: Long, val tokenSuspect: Boolean)

/**
 * WS-клиент сервера multiagents на OkHttp WebSocketListener + корутинах.
 * Зеркало поведение useServer() из web api.ts:
 * - backoff реконнекта 1s→30s, сброс attempt на успешном onOpen;
 * - offline-outbox с flush по порядку после onOpen;
 * - [onReconnect] после каждого успешного (ре)коннекта — ресинхронизация состояния
 *   (навышка-потребитель шлёт load_context активного контекста);
 * - baseUrl/token перечитываются ПЕРЕД каждой попыткой connect (смена настроек);
 * - [onTokenSuspect]: два+ эпизода подряд «connect→close до open» при живом токене —
 *   reauth-bootstrap вместо молчаливого цикла (web iter4 #3); успешный onOpen сбрасывает
 *   счётчик и взводит reauth-право заново.
 *
 * Не тестируется на JVM (сетевая часть); чистые компоненты — WsUrl/Outbox/nextReconnectDelayMs.
 *
 * @param baseUrlProvider актуальный http(s)-адрес сервера (после смены настроек).
 * @param tokenProvider   токен авторизации или null (сервер без auth).
 * @param scope           скоуп клиента: реконнект-цикл и колбэки живут в нём;
 *                        вызывающий код должен отменить его через [close].
 */
class WsClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String?,
    private val scope: CoroutineScope,
) {

    private val outbox = Outbox()

    /** Замок для webSocket/attempt/closed: send() из UI-потока + колбэки OkHttp IO-потока. */
    private val lock = Any()

    /** Открытый (или открывающийся) сокет текущего эпизода — для send() из UI-потока. */
    @Volatile
    private var webSocket: WebSocket? = null

    /** Сокет текущего эпизода сразу после newWebSocket — чтобы close() мог отменить
     *  ожидание соединения ещё до onOpen (иначе колбэк onFailure не пришёл бы). */
    @Volatile
    private var episodeSocket: WebSocket? = null

    private var attempt = 0
    private var closed = false

    /** Счётчик close-before-open эпизодов (web iter4 #3) — доступ под [lock]. */
    private val reauth = ReauthEpisodes()

    private val _status = MutableStateFlow(ConnStatus.CONNECTING)

    /** Текущее состояние соединения. */
    val status: StateFlow<ConnStatus> = _status.asStateFlow()

    // Буферизованный SharedFlow: колбэки OkHttp эмитят из своего потока, потребители
    // собираются в корутинах scope — tryEmit не блокирует reader-поток сокета.
    private val _incoming = MutableSharedFlow<ServerMsg>(extraBufferCapacity = 256)

    /** Декодированные сообщения сервера (общий поток на всех потребителей). */
    val incoming: SharedFlow<ServerMsg> = _incoming.asSharedFlow()

    /**
     * Колбэк ресинхронизации: вызывается после каждого успешного (в т.ч. повторного)
     * onOpen — типичный потребитель отправляет load_context активного контекста.
     * Исключения глотаются и логируются, клиент не падает.
     */
    var onReconnect: (() -> Unit)? = null

    /**
     * Хук suspect-токена (web iter4 #3): ≥2 эпизода подряд «close до open» при
     * непустом токене → wiring делает reauth-bootstrap (перехват свежего токена)
     * вместо обычного backoff-пауза-повтора; после хука цикл продолжает backoff
     * (следующая попытка подхватит обновлённый токен из tokenProvider).
     * Исключения глотаются и логируются в reconnectLoop.
     */
    var onTokenSuspect: (suspend () -> Unit)? = null

    private val httpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS) // обнаруживать мёртвые соединения
        .readTimeout(0, TimeUnit.MILLISECONDS) // WS не должен отваливаться по read-timeout
        .build()

    init {
        scope.launch { reconnectLoop() }
    }

    /**
     * Реконнект-цикл: один эпизод [awaitConnection] → пауза backoff → повтор,
     * пока не вызван [close].
     */
    private suspend fun reconnectLoop() {
        while (scope.isActive && !isClosed()) {
            setStatus(ConnStatus.CONNECTING)
            val result = awaitConnection()
            if (result.tokenSuspect) {
                Log.d(TAG, "Токен под подозрением — reauth-bootstrap")
                try {
                    onTokenSuspect?.invoke()
                } catch (e: Exception) {
                    Log.w(TAG, "onTokenSuspect error", e)
                }
            }
            if (isClosed()) return
            Log.d(TAG, "Реконнект через ${result.delayMs} ms (attempt=$attempt)")
            delay(result.delayMs)
        }
    }

    /**
     * Один эпизод сокета: резюмит себя [EpisodeResult] (задержка до следующей попытки +
     * suspect-токен). Выход из цикла — по проверке [isClosed] в reconnectLoop.
     */
    private suspend fun awaitConnection(): EpisodeResult = suspendCancellableCoroutine { cont ->
        // Резюм ровно один раз: onFailure и onClosed могут прийти оба.
        val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
        // Открывался ли сокет ЭТОГО эпизода хоть раз (web iter4 #3: everOpened).
        val everOpened = java.util.concurrent.atomic.AtomicBoolean(false)

        fun scheduleRetry() {
            if (!resumed.compareAndSet(false, true)) return
            if (!cont.isActive) return // цикл уже свернулся (close/cancel)
            val (delayMs, suspect) = synchronized(lock) {
                // close-before-open учитывается в streak; две неудачные попытки подряд
                // при непустом токене → один reauth-захват за эпизод. Первая неудача
                // ничего не делает: сервер просто лежал/рестартовался — ретрай обычно
                // проходит, и streak сбрасывается onOpen'ом.
                val suspect = if (everOpened.get()) {
                    false
                } else {
                    reauth.recordCloseBeforeOpen(hasLiveToken = !tokenProvider().isNullOrBlank())
                }
                nextReconnectDelayMs(attempt).also { attempt += 1 } to suspect
            }
            cont.resume(EpisodeResult(delayMs, suspect))
        }

        val wsUrl = currentWsUrl()
        Log.d("WsClient", "Подключение к: ${wsUrl.substringBefore('?')} (baseUrl='${baseUrlProvider()}')")
        val request = Request.Builder().url(wsUrl).build()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                everOpened.set(true)
                synchronized(lock) {
                    this@WsClient.webSocket = webSocket
                    attempt = 0 // успешный коннект — сброс backoff
                    // Успешный коннект обнуляет streak close-before-open и взводит
                    // reauth-право заново (web iter4 #3, итер. #5 #1).
                    reauth.recordOpen()
                }
                // Статус CONNECTED иначе не выставляется нигде: skillsEnabled в чате
                // (connection == CONNECTED) был бы false навсегда — пункт «🧩 Навыки…»
                // меню «📎» и пилюля SkillsPicker'а никогда бы не активировались.
                setStatus(ConnStatus.CONNECTED)
                flushOutbox(webSocket)
                try {
                    onReconnect?.invoke()
                } catch (e: Exception) {
                    Log.w(TAG, "onReconnect error", e)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg: ServerMsg = try {
                    ServerJson.decodeFromString(ServerMsg.serializer(), text)
                } catch (e: SerializationException) {
                    // Кривой/неизвестный type — проглотить, соединение не ронять.
                    Log.w(TAG, "Не удалось декодировать сообщение сервера: ${e.message}")
                    return
                }
                _incoming.tryEmit(msg)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Эхо-закрытие по требованиям протокола; финальный статус — в onClosed.
                webSocket.close(NORMAL_CLOSURE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                clearSocket(webSocket)
                setStatus(ConnStatus.DISCONNECTED)
                scheduleRetry()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                clearSocket(webSocket)
                setStatus(ConnStatus.DISCONNECTED)
                scheduleRetry()
                // При плановом close() сбой ожидаем — не шумим.
                if (!isClosed()) Log.w(TAG, "WS-сбой: ${t.message}")
            }
        }
        val ws = httpClient.newWebSocket(request, listener)
        synchronized(lock) {
            if (episodeSocket === null || episodeSocket === ws) episodeSocket = ws
        }
        // Если close() успел вызваться до регистрации — отменяем немедленно.
        if (isClosed()) ws.cancel()
        cont.invokeOnCancellation { ws.cancel() }
    }

    /**
     * Отправка сообщения клиент → сервер.
     * ONLINE — шлём через сокет сразу; иначе кладём в offline-outbox (flush при реконнекте).
     */
    fun send(msg: CliMsg): SendResult {
        val json = ServerJson.encodeToString(CliMsg.serializer(), msg)
        val ws = webSocket
        // OkHttp 5: у WebSocket нет isOpen; send() возвращает false, если сокет уже закрыт.
        if (ws != null && ws.send(json)) {
            return SendResult(delivered = true, evictedOlder = false)
        }
        // Офлайн (или сокет отдал message=false): кладём в outbox — сообщение не теряется.
        val r = outbox.offer(json)
        return SendResult(delivered = false, evictedOlder = r.evictedOlder)
    }

    /**
     * Принудительный пересборка текущей сессии при живой смене кредов (url/token):
     * отменяет открытый/открывающийся сокет и сбрасывает backoff-счётчик, чтобы
     * следующая попытка подключилась к НОМУ baseUrl/token — провайдеры перечитываются
     * перед каждым connect. Outbox не трогается: неотправленные сообщения выйдут при
     * успешном onOpen новой сессии. Из уже [close]нутого клиента — no-op.
     *
     * Вызывается wiring'ом из updateCredentials-пути (AppRoot → AppViewModel);
     * поток произвольный (синхронизировано под [lock]). Пауза до ретрая ≤ 1с
     * (attempt сброшен в 0) — быстрее, чем ждать истечения текущего backoff.
     */
    fun reconnectNow() {
        val stale = synchronized(lock) {
            if (closed) return
            attempt = 0
            // Оба слота чистим: onFailure старого сокета придёт и резюмнет эпизод
            // (scheduleRetry → delay ≤1с → новая попытка); новый сокет зарегистрируется,
            // т.к. episodeSocket == null.
            val stale = episodeSocket
            webSocket = null
            episodeSocket = null
            stale
        }
        // cancel() гарантированно дёргает onFailure/onClosed → resume эпизода.
        stale?.cancel()
    }

    /** Закрыть клиент: остановить цикл реконнекта, отменить сокет и shut down OkHttp. */
    fun close() {
        val ws = synchronized(lock) {
            closed = true
            episodeSocket
        }
        // cancel() гарантированно дёргает onFailure → resume эпизода → выход из цикла.
        ws?.cancel()
        webSocket?.cancel()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    // ============ Приватные хелперы ============

    /** Flush outbox после onOpen: по одному; если сокет закрылся — остаток остаётся. */
    private fun flushOutbox(ws: WebSocket) {
        var sentCount = 0
        while (webSocket === ws) {
            val json = outbox.poll() ?: break
            if (!ws.send(json)) {
                // Редкая гонка «закрылось между проверкой и send» — откат в голову,
                // порядок очереди сохранён, хвост уйдёт при следующем flush.
                outbox.pushFront(json)
                break
            }
            sentCount++
        }
        if (sentCount > 0) Log.d(TAG, "Outbox flush: отправлено $sentCount")
    }

    /** Сбросить текущий сокет, если это ещё он (защита от гонки старых эпизодов). */
    private fun clearSocket(ws: WebSocket) {
        synchronized(lock) {
            if (webSocket === ws) webSocket = null
        }
    }

    /** WS-URL с актуальными baseUrl/token (перечитываются перед каждой попыткой). */
    private fun currentWsUrl(): String = buildWsUrl(baseUrlProvider(), tokenProvider())

    private fun setStatus(s: ConnStatus) {
        _status.value = s
    }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private companion object {
        const val TAG = "WsClient"
        const val NORMAL_CLOSURE = 1000
    }
}
