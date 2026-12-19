package soft.eac.agentsclient.data.net

/**
 * Offline-очередь неотправленных сообщений (зеркало outbox из web api.ts: useServer).
 *
 * Семантика (api.ts SendResult): текущее сообщение НИКОГДА не теряется молча —
 * при переполнении вытесняется самое СТАРОЕ, о чём сообщает [OfferResult.evictedOlder].
 * При flush (drain) убирается только реально «отправленное»: если сокет закрылся
 * посередине очереди, хвост остаётся в outbox до следующего flush.
 *
 * Чистый класс без зависимостей от OkHttp/Android — тестируется на JVM.
 * Потокобезопасен: offer/drain/clear синхронизированы на внутреннем замке.
 */
class Outbox(private val max: Int = 50) {

    /**
     * Результат [offer] — зеркало SendResult из web api.ts.
     *
     * @property delivered здесь всегда `false` (сообщение закешировано, не отправлено);
     *   `true` возможен только при прямой отправке через сокет в WsClient.send().
     * @property evictedOlder `true`, если из переполненного outbox вытеснено самое
     *   СТАРОЕ сообщение (текущее [item] осталось в очереди и будет доставлено).
     */
    data class OfferResult(
        val delivered: Boolean = false,
        val evictedOlder: Boolean,
    )

    private val lock = Any()
    private val items = ArrayDeque<String>()

    /** Количество сообщений в очереди. */
    val size: Int
        get() = synchronized(lock) { items.size }

    /**
     * Добавить [item] в конец очереди.
     *
     * Если очередь уже заполнена (== [max]), сначала удаляется самое старое
     * сообщение (drop-oldest), затем добавляется новое — текущее остаётся всегда.
     *
     * @return [OfferResult]: delivered=false; evictedOlder=true — если было
     *   вытеснено старое сообщение.
     */
    fun offer(item: String): OfferResult = synchronized(lock) {
        var evicted = false
        if (items.size >= max) {
            items.removeFirst()
            evicted = true
        }
        items.addLast(item)
        OfferResult(delivered = false, evictedOlder = evicted)
    }

    /**
     * Flush по порядку: забирает из головы очереди элементы, пока [canSend] возвращает
     * `true` (аналог цикла `while sent < len && ws.OPEN` в api.ts flushOutbox).
     * Ровно взятые элементы удаляются из очереди; при `canSend() == false` остаток
     * сохраняется — он уйдёт при следующем flush (после реконнекта).
     *
     * @param canSend проверочный колбэк: вызывается ПЕРЕД взятием каждого элемента,
     *   `true` — «сокет открыт, можно слать».
     * @return список взятых (отправленных) элементов в исходном порядке.
     */
    fun drain(canSend: () -> Boolean): List<String> = synchronized(lock) {
        val sent = ArrayList<String>()
        while (items.isNotEmpty() && canSend()) {
            sent += items.removeFirst()
        }
        sent
    }

    /**
     * Забрать и удалить один элемент из головы очереди (null — очередь пуста).
     * Используется WsClient.flushOutbox: берём ПОПОЛЁМНО и отправляем, при неудаче
     * откатываем через [pushFront] — порядок сохраняется.
     */
    fun poll(): String? = synchronized(lock) { items.removeFirstOrNull() }

    /**
     * Положить [item] в ГОЛОВУ очереди (откат уже взятого элемента при неудачной
     * отправке во flush). Вытеснения по лимиту не делает — это откат своего же элемента.
     */
    fun pushFront(item: String) = synchronized(lock) { items.addFirst(item) }

    /** Полностью очистить очередь. */
    fun clear() = synchronized(lock) { items.clear() }
}
