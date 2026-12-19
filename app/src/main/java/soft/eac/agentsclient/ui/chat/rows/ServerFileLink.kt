package soft.eac.agentsclient.ui.chat.rows

import soft.eac.agentsclient.data.net.serverFileQueryPath

/**
 * Классификация ссылок на файлы сервера multiagents в markdown-сообщениях
 * (фича владельца 19 дек: «скачивание файлов по ссылкам, всё в рамках приложения»).
 *
 * Сервер маскирует пути к файлам контекста ссылками `[poem.txt](/api/files?ctx=…&path=…)`
 * (server/src/context-store.ts maskPaths), которые [resolveRelativeMarkdownLinks]
 * приводит к абсолютным `http://host/api/files?…`. Тап по такой ссылке перехватывается
 * кастомным UriHandler'ом в MarkdownText и маршрутизируется по типу:
 * IMAGE → lightbox ([soft.eac.agentsclient.ui.chat.ImageViewer]), TEXT → текстовый
 * оверлей, OTHER → скачивание + системный просмотрщик через FileProvider.
 *
 * Чистые JVM-функции — покрыты unit-тестами (ServerFileLinkTest).
 */

/** Тип файла сервера для маршрутизации тапа по ссылке /api/files?…. */
enum class ServerFileType { IMAGE, TEXT, OTHER }

/**
 * Ссылка ведёт на файлы настроенного сервера (GET /api/files)? Абсолютный URL должен
 * начинаться с `<base>/api/files` с граничным символом после префикса (?, #, / или конец
 * строки) — `/api/files-like` НЕ считается endpoint'ом файлов; пустая база (резолв
 * выключен) → false; чужой хост → false.
 */
fun isServerFileUrl(url: String, base: String): Boolean {
    val b = base.trim().trimEnd('/')
    if (b.isBlank()) return false
    val prefix = b + "/api/files"
    if (!url.startsWith(prefix)) return false
    if (url.length == prefix.length) return true
    return url[prefix.length] in charArrayOf('?', '#', '/')
}

/** Расширение файла из query-параметра `path` ссылки, в нижнем регистре; "" если нет. */
fun serverFileExtension(url: String): String {
    val path = serverFileQueryPath(url) ?: return ""
    val name = path.substringAfterLast('/')
    val dot = name.lastIndexOf('.')
    // Без точки или пустое расширение (".gitignore", "file.") → нет расширения.
    if (dot <= 0 || dot == name.lastIndex) return ""
    return name.substring(dot + 1).lowercase()
}

/** Картинки — открываем существующим lightbox (не грузим байты лишний раз). */
private val IMAGE_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif",
)

/** Текстовые форматы — предпросмотр символов в оверлее (файлы БЕЗ расширения НЕ сюда). */
private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "markdown", "json", "csv", "tsv", "log", "xml",
    "yml", "yaml", "toml", "ini", "html", "css", "js", "kt", "java",
    "py", "sh", "sql",
)

/** Из TEXT-расширений «кодовые» — моноширинный шрифт в превью (txt/md/log — пропорциональный). */
private val CODE_EXTENSIONS = TEXT_EXTENSIONS - setOf("txt", "md", "markdown", "log")

/**
 * Классификация файла сервера по расширению из `path`-query: IMAGE / TEXT / OTHER.
 * Нет query, нет path или файл без расширения → OTHER (скачивание + системный просмотрщик).
 */
fun classifyServerFile(url: String): ServerFileType {
    val ext = serverFileExtension(url)
    return when {
        ext in IMAGE_EXTENSIONS -> ServerFileType.IMAGE
        ext in TEXT_EXTENSIONS -> ServerFileType.TEXT
        else -> ServerFileType.OTHER
    }
}

/** Моноширинный ли шрифт для текстового превью ([serverFileExtension] ∈ кодовые)? */
fun isMonospaceServerFile(url: String): Boolean = serverFileExtension(url) in CODE_EXTENSIONS
