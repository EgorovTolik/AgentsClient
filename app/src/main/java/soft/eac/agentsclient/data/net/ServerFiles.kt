package soft.eac.agentsclient.data.net

import android.webkit.MimeTypeMap
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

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

/**
 * Файл превышает hard-cap загрузки (бросает [RestClient.downloadFile] / [RestClient.downloadToFile]).
 * Сообщение обобщено (R13, nit): кап живёт и у TEXT-превью (свой лимит), и у OTHER-стриминга —
 * «для предпросмотра» уже не описывает оба пути.
 */
class FileTooLargeException(maxBytes: Long) : Exception("Файл слишком большой (>$maxBytes байт)")

/**
 * Hard-cap чтения файла в память ([RestClient.downloadFile]). Поднят с 32 МБ до 256 МБ
 * по решению владельца 19 дек: реальные APK (в т.ч. debug-сборки) крупнее 32 МБ и должны
 * скачиваться для установки через OTHER-просмотрщик. Байты живут в куче — на low-RAM
 * устройствах крупный файл может стоить OOM; осознанный trade-off (фича sideloading).
 */
const val SERVER_FILE_MAX_DOWNLOAD_BYTES: Long = 256L * 1024 * 1024

/**
 * Отдельный cap закачки байтов для TEXT-превью ([RestClient.downloadFile] с параметром
 * [maxBytes], R13 L-1/G-T1): .log на 100–250 МБ не должен целиком ложиться в кучу —
 * при показе всё равно обрезается ~[MAX_TEXT_CHARS] символов (~1 МБ), 16 МБ за глаза.
 * Превышение → [FileTooLargeException] → Error-состояние viewer'а. OTHER-путь
 * ([SERVER_FILE_MAX_DOWNLOAD_BYTES] через стриминг на диск) этим лимитом НЕ ограничен.
 */
const val TEXT_PREVIEW_MAX_DOWNLOAD_BYTES: Long = 16L * 1024 * 1024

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
 * пусто/мусор → `file`. Служебные сегменты "."/".." тоже отбраковываются в `file`
 * (иначе запись в кэш дала бы IOException вместо деградации в сообщение; N8-F2).
 * Чистая JVM-функция — покрыта unit-тестами.
 */
fun filenameFromServerFileUrl(url: String): String {
    val path = serverFileQueryPath(url) ?: return "file"
    val base = path.substringAfterLast('/')
    val sanitized = buildString(base.length) {
        for (c in base) if (c != '/' && c != '\\' && !c.isISOControl()) append(c)
    }
    val name = sanitized.ifBlank { "file" }
    return if (name == "." || name == "..") "file" else name
}

/**
 * Ссылка указывает на apk-файл: расширение `apk` в любом регистре у basename параметра
 * `path`. Триггер ветки установки OTHER-просмотрщика
 * ([soft.eac.agentsclient.ui.files.OtherFileContent]): без неё установщик отклоняет
 * ACTION_VIEW apk. Чистая JVM-функция — покрыта unit-тестами.
 */
internal fun isApkUrl(url: String): Boolean {
    val path = serverFileQueryPath(url) ?: return false
    val name = path.substringAfterLast('/')
    val ext = name.substringAfterLast('.', "")
    return ext.equals("apk", ignoreCase = true)
}

/**
 * Расширения markdown для текстового превью (фича владельца 19 дек: переключение
 * текст ↔ форматированный вид в [soft.eac.agentsclient.ui.files.ServerFileViewer]).
 * `.mdx` сознательно НЕ включён — другой формат. Единый источник для UI-детекта.
 */
internal val SERVER_MARKDOWN_EXTENSIONS = setOf("md", "markdown")

/**
 * Имя файла — markdown: последний сегмент после '.' входит в [SERVER_MARKDOWN_EXTENSIONS]
 * в любом регистре ("README.MD" → true). Имена без расширения, dotfile'ы (".bashrc",
 * ".md": ведущая точка — часть имени) и хвостовая точка ("file.md." → пустое расширение)
 * markdown не считаются — по sanitize-семантике [filenameFromServerFileUrl] /
 * [galleryImageTarget]. Чистая JVM-функция — покрыта unit-тестами.
 */
fun isMarkdownFilename(name: String): Boolean {
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot >= name.lastIndex) return false
    return name.substring(dot + 1).lowercase() in SERVER_MARKDOWN_EXTENSIONS
}

/**
 * Короткий детерминированный хэш URL: первые 6 hex-символов SHA-256 от UTF-8 байтов ссылки.
 * Суффикс кэш-имени OTHER-просмотра ([serverFileCacheFilename]): одно и то же имя файла из
 * разных чатов (a/b.txt vs c/b.txt) больше не перезаписывает кэш чужого просмотра, а один
 * и тот же URL всегда даёт одно имя (N8-F2). internal — чистая JVM-функция, покрыта тестами.
 */
internal fun shortUrlHash(url: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }.substring(0, 6)
}

/**
 * Имя файла для кэша `cacheDir/file-viewer/`: исходное имя + `-<6 hex от SHA-256(url)>`
 * перед расширением (dots в начале имени — часть имени, не расширение: ".bashrc" →
 * ".bashrc-<hash>"). Коллизий между разными URL практически нет; стабильно для одного URL.
 * Имя в TopBar просмотра остаётся исходным. Чистая JVM-функция.
 */
fun serverFileCacheFilename(url: String): String {
    val name = filenameFromServerFileUrl(url)
    val dot = name.lastIndexOf('.')
    val suffix = "-" + shortUrlHash(url)
    return if (dot > 0) name.substring(0, dot) + suffix + name.substring(dot) else name + suffix
}

/**
 * Декодирование байтов текста сервера для превью (L-1): строго UTF-8 (REPORT-политика —
 * любой malformed-вход бросает исключение), при неудаче — тихий fallback windows-1251
 * (типичный кейс: русскоязычные txt из редакторов Windows; Android его знает).
 * Ведущий BOM (U+FEFF) из успешного UTF-8-результата убирается. Чистая JVM-функция —
 * покрыта unit-тестами.
 */
fun decodeServerFileText(bytes: ByteArray): String {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        // Ведущий BOM (EF BB BF) декодируется штатно в U+FEFF — удаляем его из начала строки.
        decoder.decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        String(bytes, Charset.forName("windows-1251"))
    }
}

// ---------- Галерея: цель сохранения картинки (фича владельца 19 дек: «Сохранить в галерею») ----------

/**
 * Расширения картинок серверных ссылок — единый источник для классификации тапа
 * ([soft.eac.agentsclient.ui.chat.rows.classifyServerFile]) и цели сохранения в галерею.
 */
internal val SERVER_IMAGE_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif",
)

/**
 * Цель сохранения картинки в галерею: имя файла + image-MIME по расширению.
 * Картиночное расширение (в любом регистре) — имя сохраняется как есть; расширение
 * отсутствует/не картинкой (включая dotfile без расширения) → добавляется `.png`.
 * Хвостовые точки в имени отбрасываются, чтобы «file.» не давало «file..png» (N-1).
 * Чистая JVM-функция (без MimeTypeMap — таблица известна заранее) — покрыта тестами.
 */
fun galleryImageTarget(filename: String): GalleryImageTarget {
    val dot = filename.lastIndexOf('.')
    val ext = if (dot > 0 && dot < filename.lastIndex) {
        filename.substring(dot + 1).lowercase()
    } else {
        ""
    }
    return if (ext in SERVER_IMAGE_EXTENSIONS) {
        GalleryImageTarget(filename, imageMimeTypeForExtension(ext))
    } else {
        // Хвостовые точки отбрасываем: «file.» → «file.png», а не «file..png».
        val base = filename.trimEnd('.')
        GalleryImageTarget("$base.png", "image/png")
    }
}

/** Цель сохранения в галерею: итоговое имя файла и его MIME-тип. */
data class GalleryImageTarget(val filename: String, val mimeType: String)

/** Image-MIME по расширению картинки из [SERVER_IMAGE_EXTENSIONS] (чистый табличный маппинг). */
internal fun imageMimeTypeForExtension(ext: String): String = when (ext.lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "bmp" -> "image/bmp"
    // MediaStore системно знает HEIF-семейство (heic/heif) и AVIF.
    "heic", "heif" -> "image/heif"
    "avif" -> "image/avif"
    else -> "image/png"
}

/**
 * MIME по расширению файла через системный MimeTypeMap (фолбэк application/octet-stream
 * для неизвестных). Общий хелпер просмотра скачанных файлов ([soft.eac.agentsclient.ui.files]
 * — FileProvider intent) и вставки в MediaStore. internal — общий UI-хелпер, не дублировать.
 */
internal fun mimeTypeForFilename(filename: String): String {
    val ext = filename.substringAfterLast('.', "")
    val guessed = ext.lowercase().let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
    return guessed ?: "application/octet-stream"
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
