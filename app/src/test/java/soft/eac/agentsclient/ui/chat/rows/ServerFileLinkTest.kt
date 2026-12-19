package soft.eac.agentsclient.ui.chat.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Юнит-тесты классификации ссылок серверных файлов (фича владельца 19 дек:
 * файлы по ссылкам чата внутри приложения). Чистая JVM-логика — ServerFileLink.kt.
 */
class ServerFileLinkTest {

    private val base = "http://192.168.1.10:3000"

    // ---------- isServerFileUrl ----------

    @Test
    fun `ссылка на api files нашего сервера распознана`() {
        assertTrue(
            isServerFileUrl("$base/api/files?ctx=abc&path=poem.txt", base)
        )
    }

    @Test
    fun `база с завершающим слэшем не ломает сравнение`() {
        assertTrue(isServerFileUrl("$base/api/files?ctx=a&path=x.md", "$base/"))
        assertTrue(isServerFileUrl("$base/api/files?ctx=a&path=x.md", " $base "))
    }

    @Test
    fun `чужой хост отклонён`() {
        assertFalse(isServerFileUrl("http://evil.com/api/files?ctx=a&path=x.txt", base))
        assertFalse(isServerFileUrl("https://other-host:3000/api/files?ctx=a&path=x.txt", base))
    }

    @Test
    fun `другой путь того же хоста отклонён`() {
        assertFalse(isServerFileUrl("$base/api/agents", base))
        // Префиксная ловушка: /api/files-like — НЕ endpoint файлов.
        assertFalse(isServerFileUrl("$base/api/files-extra?x=1", base))
    }

    @Test
    fun `пустая база — резолв выключен, false`() {
        assertFalse(isServerFileUrl("$base/api/files?ctx=a&path=x.txt", ""))
        assertFalse(isServerFileUrl("http://x/api/files?path=x.txt", "   "))
    }

    // ---------- classifyServerFile ----------

    private fun url(path: String) = "$base/api/files?ctx=c1&path=$path"

    @Test
    fun `картинки по расширению из path-query`() {
        for (ext in listOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif")) {
            assertEquals(".$ext → IMAGE", ServerFileType.IMAGE, classifyServerFile(url("photo.$ext")))
        }
    }

    @Test
    fun `регистр расширения не важен`() {
        assertEquals(ServerFileType.IMAGE, classifyServerFile(url("Photo.PNG")))
        assertEquals(ServerFileType.TEXT, classifyServerFile(url("NOTES.TXT")))
        assertEquals(ServerFileType.TEXT, classifyServerFile(url("Readme.MD")))
    }

    @Test
    fun `текстовые форматы распознаны`() {
        val textExts = listOf(
            "txt", "md", "markdown", "json", "csv", "tsv", "log", "xml",
            "yml", "yaml", "toml", "ini", "html", "css", "js", "kt", "java",
            "py", "sh", "sql",
        )
        for (ext in textExts) {
            assertEquals(".$ext → TEXT", ServerFileType.TEXT, classifyServerFile(url("file.$ext")))
        }
    }

    @Test
    fun `прочие расширения — OTHER`() {
        assertEquals(ServerFileType.OTHER, classifyServerFile(url("archive.zip")))
        assertEquals(ServerFileType.OTHER, classifyServerFile(url("photo.pdf")))
        assertEquals(ServerFileType.OTHER, classifyServerFile(url("movie.mp4")))
    }

    @Test
    fun `файл без расширения — OTHER, а не TEXT`() {
        assertEquals(ServerFileType.OTHER, classifyServerFile(url("README")))
        assertEquals(ServerFileType.OTHER, classifyServerFile(url("Makefile")))
        // Скрытый файл вида .gitignore — «расширения» нет.
        assertEquals(ServerFileType.OTHER, classifyServerFile(url(".gitignore")))
    }

    @Test
    fun `url без query и без path-параметра — OTHER`() {
        assertEquals(ServerFileType.OTHER, classifyServerFile("$base/api/files"))
        assertEquals(ServerFileType.OTHER, classifyServerFile("$base/api/files?ctx=c1"))
        assertEquals(ServerFileType.OTHER, classifyServerFile("$base/api/files?path="))
    }

    @Test
    fun `percent-decode в path — расширение из декодированного имени`() {
        // path=my%20notes.txt → "my notes.txt" → txt → TEXT
        assertEquals(ServerFileType.TEXT, classifyServerFile(url("my%20notes.txt")))
        // %2E не должен ломать: точка в кодированном виде — обычный символ имени.
        assertEquals(ServerFileType.IMAGE, classifyServerFile(url("pic%20final.jpeg")))
    }

    @Test
    fun `вложенные пути attachments и якорь после query`() {
        assertEquals(ServerFileType.IMAGE, classifyServerFile(url("attachments%2Fx.png")))
        // Сервер кодирует '/' как %2F; basename берётся после последнего слэша уже ПОСЛЕ decode.
        assertEquals(ServerFileType.TEXT, classifyServerFile(url("dir%2Fnotes.md")))
        // Фрагмент/лишние параметры после path не мешают.
        assertEquals(
            ServerFileType.TEXT,
            classifyServerFile("$base/api/files?ctx=c1&path=doc.json&extra=1"),
        )
    }

    @Test
    fun `плюс в имени файла остаётся литералом`() {
        // '+' в query-путях — литерал (percentDecode не трогает), расширение определяется корректно.
        assertEquals(ServerFileType.TEXT, classifyServerFile(url("a+b.log")))
    }

    // ---------- isMonospaceServerFile ----------

    @Test
    fun `кодовые расширения моноширинные, txt и md — нет`() {
        assertTrue(isMonospaceServerFile(url("Main.kt")))
        assertTrue(isMonospaceServerFile(url("script.py")))
        assertTrue(isMonospaceServerFile(url("data.json")))
        assertFalse(isMonospaceServerFile(url("poem.txt")))
        assertFalse(isMonospaceServerFile(url("README.md")))
        assertFalse(isMonospaceServerFile(url("run.log")))
        // Не-текстовый файл — не моноширинный (ветка OTHER вообще его не показывает).
        assertFalse(isMonospaceServerFile(url("photo.png")))
    }
}
