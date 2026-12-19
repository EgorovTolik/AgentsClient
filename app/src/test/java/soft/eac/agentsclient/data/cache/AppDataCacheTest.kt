package soft.eac.agentsclient.data.cache

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.ContextMeta
import java.io.File
import java.nio.file.Files

/**
 * Тесты офлайн-кэша [AppDataCache] (фидбек владельца 19 дек): round-trip contexts/messages,
 * лимит хвоста в 300 сообщений, null при отсутствии/битости файла, изоляция имени файла
 * от path-traversal (экзотический ctxId → хэш, файл остаётся внутри offline-cache).
 */
class AppDataCacheTest {

    private lateinit var baseDir: File
    private lateinit var cache: AppDataCache

    @Before
    fun setUp() {
        baseDir = Files.createTempDirectory("appdatacache").toFile()
        cache = AppDataCache(baseDir)
    }

    // ---------- фикстуры ----------

    private fun ctx(id: String, name: String = "Ctx-$id") = ContextMeta(
        id = id, name = name, createdAt = 0, activeAgentId = "a1", lastMessageAt = 1L
    )

    private fun msg(i: Int, role: ChatRole = ChatRole.USER, text: String = "m$i", thinking: String? = null) =
        ChatMessage(role = role, text = text, ts = i.toLong(), id = "msg-$i", thinking = thinking)

    private val messagesDir: File get() = File(baseDir, "offline-cache/messages")

    // ---------- contexts ----------

    @Test
    fun `loadContexts возвращает null, когда файла нет`() = runBlocking {
        assertNull(cache.loadContexts())
    }

    @Test
    fun `contexts round-trip`() = runBlocking {
        val list = listOf(ctx("c1"), ctx("c2", name = "Второй"))
        cache.saveContexts(list)
        assertEquals(list, cache.loadContexts())
    }

    @Test
    fun `битый contexts-json читается как null (не падает)`() = runBlocking {
        cache.saveContexts(listOf(ctx("c1")))
        File(baseDir, "offline-cache/contexts.json").writeText("{ это не json")
        assertNull(cache.loadContexts())
    }

    // ---------- messages ----------

    @Test
    fun `messages round-trip`() = runBlocking {
        val msgs = listOf(msg(1), msg(2, ChatRole.ASSISTANT, thinking = "думаю"))
        cache.saveMessages("ctx-1", msgs)
        assertEquals(msgs, cache.loadMessages("ctx-1"))
    }

    @Test
    fun `история ограничивается последними 300 сообщениями (хвост, целыми)`() = runBlocking {
        val msgs = (0 until 500).map { msg(it, text = "t$it") }
        cache.saveMessages("c-long", msgs)
        val loaded = cache.loadMessages("c-long")
        assertNotNull(loaded)
        assertEquals(AppDataCache.MAX_CACHED_MESSAGES, loaded!!.size)
        // Хвост, а не голова: последние сохранённые сообщения на своих местах.
        assertEquals("t499", loaded.last().text)
        assertEquals("t200", loaded.first().text)
    }

    @Test
    fun `битый messages-json читается как null (не падает)`() = runBlocking {
        cache.saveMessages("c-broken", listOf(msg(1)))
        File(messagesDir, "c-broken.json").writeText("[[[")
        assertNull(cache.loadMessages("c-broken"))
    }

    @Test
    fun `loadMessages null, когда файла нет`() = runBlocking {
        assertNull(cache.loadMessages("no-such-ctx"))
    }

    // ---------- last-ctx ----------

    @Test
    fun `lastCtxId round-trip и удаление null-ом`() = runBlocking {
        assertNull(cache.loadLastCtxId())
        cache.saveLastCtxId("c-9")
        assertEquals("c-9", cache.loadLastCtxId())
        cache.saveLastCtxId(null)
        assertNull(cache.loadLastCtxId())
    }

    // ---------- path-traversal ----------

    @Test
    fun `экзотический ctxId не создаёт файл вне папки кэша`() = runBlocking {
        val evil = "../../evil-ctx"
        cache.saveMessages(evil, listOf(msg(1)))
        // Данные доступны через тот же ключ (детерминированное имя-хэш)…
        assertEquals(1, cache.loadMessages(evil)?.size)
        // …а физический файл — внутри messagesDir, вне его ничего не появилось.
        val files = messagesDir.listFiles()?.toList().orEmpty()
        assertEquals(1, files.size)
        assertTrue(files.single().name.startsWith(AppDataCache.HASH_PREFIX))
        // Ничего лишнего рядом: в baseDir ровно одна папка offline-cache.
        assertEquals(listOf("offline-cache"), baseDir.listFiles()?.map { it.name })
    }

    @Test
    fun `safe-id идёт в имя файла как есть`() {
        assertEquals("abc-123_X.json", AppDataCache.messageFileName("abc-123_X"))
        assertTrue(AppDataCache.messageFileName("../x").startsWith(AppDataCache.HASH_PREFIX))
        // Детерминизм хэша.
        assertEquals(AppDataCache.messageFileName("a/b"), AppDataCache.messageFileName("a/b"))
    }
}
