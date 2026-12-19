package soft.eac.agentsclient.data.cache

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.ServerJson
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Локальный офлайн-кэш чатов (фидбек владельца 19 дек: «при недоступном сервере ничего не видно»).
 *
 * Файловая раскладка внутри `baseDir/offline-cache/`:
 * - `contexts.json` — список [ContextMeta];
 * - `messages/<ctxId>.json` — история контекста ([ChatMessage]);
 * - `last-ctx.json` — id последнего активного чата (JSON-строка) для восстановления на холодном старте.
 *
 * Гарантии и решения:
 * - запись атомарная: tmp-файл + rename (атомарный move, фолбэк REPLACE_EXISTING);
 * - best-effort: IOException/SerializationException глотается (методы возвращают Unit/null) —
 *   кэш не должен ронять приложение;
 * - история ограничена хвостом из [MAX_CACHED_MESSAGES] сообщений (takeLast — резка только
 *   целыми сообщениями; офлайн нужен именно хвост);
 * - имя файла истории детерминированно выводится из ctxId: «безопасные» id (`[A-Za-z0-9_-]+`)
 *   идут как есть, экзотические — SHA-256-хэш (защита от path-traversal вроде `../x`);
 * - чистый JVM (без Android-типов): IO уходит на [ioDispatcher].
 */
class AppDataCache(
    baseDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    companion object {
        /** Максимум последних сообщений истории, кэшируемых на контекст (хвост). */
        const val MAX_CACHED_MESSAGES = 300

        internal const val CACHE_DIR = "offline-cache"
        internal const val MESSAGES_DIR = "messages"
        private const val CONTEXTS_FILE = "contexts.json"
        private const val LAST_CTX_FILE = "last-ctx.json"

        /** Id, безопасные для использования в имени файла. */
        internal val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_-]+$")

        /** Префикс файла-хэша для «экзотических» ctxId. */
        internal const val HASH_PREFIX = "h-"

        /** Имя файла истории для ctxId: safe-id как есть, иначе SHA-256-хэш (path-traversal-proof). */
        internal fun messageFileName(ctxId: String): String =
            if (SAFE_ID_REGEX.matches(ctxId)) "$ctxId.json"
            else "$HASH_PREFIX${sha256Hex(ctxId).take(32)}.json"

        private fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
                .joinToString("") { "%02x".format(it) }
    }

    private val rootDir = File(baseDir, CACHE_DIR)
    private val messagesDir = File(rootDir, MESSAGES_DIR)

    // ---------- API (suspend; ошибки IO/сериализации глотаются — best-effort) ----------

    /** Сохранить список контекстов (перетирает contexts.json). */
    suspend fun saveContexts(contexts: List<ContextMeta>) {
        withContext(ioDispatcher) {
            runCatching {
                atomicWriteText(contextsFile(), ServerJson.encodeToString(ListSerializer(ContextMeta.serializer()), contexts))
            }
        }
    }

    /** Прочитать кэш контекстов; null — файла нет или JSON битый. */
    suspend fun loadContexts(): List<ContextMeta>? = withContext(ioDispatcher) {
        runCatching {
            ServerJson.decodeFromString(ListSerializer(ContextMeta.serializer()), contextsFile().readText())
        }.getOrNull()
    }

    /**
     * Сохранить историю контекста: хвост [MAX_CACHED_MESSAGES] последних сообщений (целыми).
     * Пустой список тоже пишется — он может быть валидным состоянием «чат без истории».
     */
    suspend fun saveMessages(ctxId: String, messages: List<ChatMessage>) {
        val tail = messages.takeLast(MAX_CACHED_MESSAGES)
        withContext(ioDispatcher) {
            runCatching {
                atomicWriteText(messageFile(ctxId), ServerJson.encodeToString(ListSerializer(ChatMessage.serializer()), tail))
            }
        }
    }

    /** Прочитать кэш истории контекста; null — файла нет или JSON битый. */
    suspend fun loadMessages(ctxId: String): List<ChatMessage>? = withContext(ioDispatcher) {
        runCatching {
            ServerJson.decodeFromString(ListSerializer(ChatMessage.serializer()), messageFile(ctxId).readText())
        }.getOrNull()
    }

    /** Запомнить последний активный чат; null — удалить запись. */
    suspend fun saveLastCtxId(ctxId: String?) {
        withContext(ioDispatcher) {
            runCatching {
                val file = lastCtxFile()
                if (ctxId == null) file.delete() else atomicWriteText(file, ServerJson.encodeToString(String.serializer(), ctxId))
            }
        }
    }

    /** Последний активный чат; null — не сохранён / файл битый. */
    suspend fun loadLastCtxId(): String? = withContext(ioDispatcher) {
        runCatching {
            ServerJson.decodeFromString(String.serializer(), lastCtxFile().readText()).ifEmpty { null }
        }.getOrNull()
    }

    /**
     * Удалить кэш истории контекста (ревью 78cf035, L-1): вызывается на context_deleted,
     * иначе файл истории остаётся сиротой в filesDir навсегда. Нет файла — no-op.
     */
    suspend fun deleteMessages(ctxId: String) {
        withContext(ioDispatcher) {
            runCatching { messageFile(ctxId).delete() }
        }
    }

    // ---------- Файлы и атомарная запись ----------

    private fun contextsFile(): File = File(rootDir, CONTEXTS_FILE)
    private fun lastCtxFile(): File = File(rootDir, LAST_CTX_FILE)

    /** Файл истории для ctxId (имя уже очищено [messageFileName] — path-traversal исключён). */
    internal fun messageFile(ctxId: String): File = File(messagesDir, messageFileName(ctxId))

    /**
     * Запись tmp → rename: читатель видит либо старое, либо новое состояние файла.
     * Имя tmp уникально (UUID) — два параллельных писателя одного файла не затирают
     * друг друга tmp (ревью 78cf035, L-2).
     */
    private fun atomicWriteText(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${java.util.UUID.randomUUID()}.tmp")
        try {
            tmp.writeText(text)
            Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            // После успешного move файла нет; при исключении writeText/move удаляем сироту
            // (ревью 46403d2, N-1): раньше общий tmp перезаписывался фейлами, теперь имя
            // уникальное — без очистки каждая упавшая запись оставляла бы файл навсегда.
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }
}
