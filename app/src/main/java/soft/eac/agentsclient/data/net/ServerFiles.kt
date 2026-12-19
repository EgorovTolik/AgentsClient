package soft.eac.agentsclient.data.net

/**
 * Скачивание файлов сервера multiagents по markdown-ссылкам чата
 * (фича владельца 19 дек: «скачивание файлов по ссылкам, всё в рамках приложения»).
 *
 * Сервер маскирует пути к файлам контекста в текстах ассистента ссылками вида
 * `[poem.txt](/api/files?ctx=<ctxId>&path=<rel>)` (server/src/context-store.ts maskPaths),
 * а GET /api/files?ctx=…&path=… отдаёт res.download с Content-Disposition (api/files.ts).
 * Здесь — чистая логика имён/URL + модель результата загрузки.
 */

/** Результат скачивания файла: имя (из path-query ссылки) + байты. */
class ServerFileDownload(
    val filename: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is ServerFileDownload && filename == other.filename && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * filename.hashCode() + bytes.contentHashCode()
}

/** Файл превышает hard-cap предпросмотра (>32 МБ): [RestClient.downloadFile] бросает его. */
class FileTooLargeException(maxBytes: Long) : Exception("Файл слишком большой для предпросмотра (>$maxBytes байт)")

/** Hard-cap чтения файла в память (потоковое чтение с лимитом; RestClient.downloadFile). */
const val SERVER_FILE_MAX_DOWNLOAD_BYTES: Long = 32L * 1024 * 1024

/**
 * Значение query-параметра `path` из ссылки /api/files?…&path=… (percent-decoded) или null,
 * если параметра нет. Query режется по '#' (фрагмент), значение — по '&' (разделитель пар).
 * internal — переиспользуется classify-логикой UI ([soft.eac.agentsclient.ui.chat.rows.classifyServerFile]).
 */
internal fun serverFileQueryPath(url: String): String? {
    val query = url.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
    if (query.isEmpty()) return null
    for (part in query.split('&')) {
        val eq = part.indexOf('=')
        if (eq <= 0) continue
        if (percentDecode(part.substring(0, eq)) == "path") {
            return percentDecode(part.substring(eq + 1))
        }
    }
    return null
}

/**
 * Имя файла для [ServerFileDownload]: basename параметра `path` ссылки (последний сегмент
 * после '/'), percent-decoded; из имени выбрасываются '/' и '\\' (путь) и управляющие
 * символы (cache-safe); пробелы/«+» — легальные символы имени, сохраняются;
 * пусто/мусор → `file`. Чистая JVM-функция — покрыта unit-тестами.
 */
fun filenameFromServerFileUrl(url: String): String {
    val path = serverFileQueryPath(url) ?: return "file"
    val base = path.substringAfterLast('/')
    val sanitized = buildString(base.length) {
        for (c in base) if (c != '/' && c != '\\' && !c.isISOControl()) append(c)
    }
    return sanitized.ifBlank { "file" }
}

/**
 * Percent-decode (%XX) в UTF-8-строку: последовательности байтов собираются и декодируются
 * одним куском (мультибайтовые символы корректны). '+' остаётся '+' (в query-путях это
 * литеральный плюс, не пробел — в отличие от URLDecoder). internal — общий с UI-классификацией.
 */
internal fun percentDecode(s: String): String {
    if (!s.contains('%')) return s
    val bytes = ByteArray(s.length)
    var n = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '%' && i + 2 < s.length) {
            val v = s.substring(i + 1, i + 3).toIntOrNull(16)
            if (v != null) {
                bytes[n++] = v.toByte()
                i += 3
                continue
            }
        }
        // Литеральный символ (латиница/кириллица в query) — дописываем его UTF-8 байты.
        for (b in c.toString().toByteArray(Charsets.UTF_8)) bytes[n++] = b
        i++
    }
    return String(bytes, 0, n, Charsets.UTF_8)
}