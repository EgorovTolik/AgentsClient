package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.cache.AppDataCache
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.CliMsg
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.RestClient
import java.nio.file.Files

/**
 * Тесты проводки офлайн-кэша в [AppStateStore] (фидбек владельца 19 дек):
 * восстановление холодного старта (contexts + последний чат с историей) из кэша и
 * не затирание кэша пустым списком контекстов. Скоуп — Unconfined (как в AppStateStoreTest),
 * IO кэша — реальный Dispatchers.IO, поэтому условия ждут через awaitUntil.
 */
class AppStateStoreOfflineCacheTest {

    private lateinit var scope: CoroutineScope
    private lateinit var sender: FakeSender
    private lateinit var sink: FakeSink
    private lateinit var baseDir: java.io.File

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
        sender = FakeSender()
        sink = FakeSink()
        baseDir = Files.createTempDirectory("store-cache").toFile()
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    // ---------- фикстуры и хелперы ----------

    private val api = MultiagentsApi(RestClient({ "http://127.0.0.1:9" }, { null }))

    private fun ctx(id: String) = ContextMeta(
        id = id, name = "Ctx-$id", createdAt = 0, activeAgentId = "a1", lastMessageAt = 1L
    )

    private fun msg(i: Int) = ChatMessage(role = ChatRole.USER, text = "m$i", ts = i.toLong())

    /** Дождаться условия (лавны кэша работают на Dispatchers.IO — нужен реальный yield). */
    private suspend fun awaitUntil(predicate: () -> Boolean): Boolean =
        withTimeoutOrNull(3_000) { while (!predicate()) delay(10) } != null

    private fun newStore(cache: AppDataCache?) = AppStateStore(api, sender, scope, sink, dataCache = cache)

    // ---------- восстановление холодного старта ----------

    @Test
    fun `холодный старт офлайн — contexts и последний чат с историей восстанавливаются из кэша`() = runBlocking {
        val cache = AppDataCache(baseDir)
        cache.saveContexts(listOf(ctx("c1"), ctx("c2")))
        cache.saveMessages("c1", listOf(msg(1), msg(2)))
        cache.saveLastCtxId("c1")

        val store = newStore(cache)
        assertTrue(awaitUntil { store.contexts.value.map { it.id } == listOf("c1", "c2") })
        // setActiveCtx случается до suspending loadMessages — ждём и историю тоже.
        assertTrue(awaitUntil { store.activeCtxId.value == "c1" && store.messages.value.isNotEmpty() })
        assertEquals("c1", store.activeCtxId.value)
        assertEquals(listOf("m1", "m2"), store.messages.value.map { it.text })
    }

    @Test
    fun `живой WS contexts перезаписывает кэш-состояние (безопасная гонка)`() = runBlocking {
        val cache = AppDataCache(baseDir)
        cache.saveContexts(listOf(ctx("old")))
        cache.saveLastCtxId(null)

        val store = newStore(cache)
        // Пока кэш ещё не применён — приходит живой contexts: кэш-заполнение пропускается.
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(ctx("live"))))
        assertTrue(awaitUntil { store.contexts.value.map { it.id } == listOf("live") })
        delay(100) // даём лавне восстановления отработать (если началась)
        assertEquals(listOf("live"), store.contexts.value.map { it.id })
    }

    // ---------- не затирание кэша ----------

    @Test
    fun `пустые contexts не затирают кэш`() = runBlocking {
        val cache = AppDataCache(baseDir)
        val seeded = listOf(ctx("c1"), ctx("c2"))
        cache.saveContexts(seeded)
        cache.saveLastCtxId(null)

        val store = newStore(cache)
        // Дожидаемся применения кэша, потом серверный пул приходит ПУСТЫМ (гонка/сбой).
        assertTrue(awaitUntil { store.contexts.value.size == 2 })
        store.onWsMessage(ServerMsg.ContextsMsg(emptyList()))
        assertTrue(awaitUntil { store.contexts.value.isEmpty() })
        delay(200) // debounce-коллектор мог бы перезаписать — даём окну отработать
        assertEquals(seeded, runBlocking { AppDataCache(baseDir).loadContexts() })
    }

    @Test
    fun `легитимно пустой живой contexts не воскрешается кэшем (F-O1)`() = runBlocking {
        val cache = AppDataCache(baseDir)
        cache.saveContexts(listOf(ctx("stale")))
        cache.saveLastCtxId(null)

        val store = newStore(cache)
        // Живой WS успевает прислать ПУСТОЙ список до применения кэша (loadContexts на IO
        // ещё не вернулся): флаг liveContextsSeen должен заблокировать seed.
        store.onWsMessage(ServerMsg.ContextsMsg(emptyList()))
        delay(300) // даём лавне восстановления отработать/отбить
        assertTrue(store.contexts.value.isEmpty())
        assertEquals(null, store.activeCtxId.value)
        // Кэш-файл не перезаписан кэшированным состоянием (он был прочитан, но не применён).
        assertEquals(listOf("stale"), cache.loadContexts()?.map { it.id })
    }

    @Test
    fun `context_deleted удаляет кэш истории контекста (L-1)`() = runBlocking {
        val cache = AppDataCache(baseDir)
        cache.saveMessages("c1", listOf(msg(1)))
        assertTrue(cache.messageFile("c1").exists())

        val store = newStore(cache)
        store.onWsMessage(ServerMsg.ContextDeletedMsg(ctxId = "c1"))
        assertTrue(awaitUntil { !cache.messageFile("c1").exists() })
    }

    @Test
    fun `без кэша стор ведёт себя как раньше (no-op проводка)`() = runBlocking {
        val store = newStore(null)
        store.onWsMessage(ServerMsg.ContextsMsg(listOf(ctx("c1"))))
        assertEquals(listOf("c1"), store.contexts.value.map { it.id })
    }

    // ---------- Фейки ----------

    private class FakeSender : WsSender {
        val sent = mutableListOf<CliMsg>()
        override fun send(msg: CliMsg): SendOutcome {
            sent += msg
            return SendOutcome(delivered = true)
        }
    }

    private class FakeSink : MessageSink {
        private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
        override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
        override fun handleStreamEvent(msg: ServerMsg) { /* не нужен здесь */ }
        override fun replaceMessages(list: List<ChatMessage>) {
            _messages.value = list
        }
    }
}
