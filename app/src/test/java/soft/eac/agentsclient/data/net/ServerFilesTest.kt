package soft.eac.agentsclient.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Чистые хелперы ServerFiles.kt (ревью R8, N8-F2 / L-1):
 * отбраковка "."/".." в имени, кэш-имя с суффиксом от URL, декодирование текста
 * с fallback windows-1251. Все функции — JVM-чистые, без Android-зависимостей.
 */
class ServerFilesTest {

    // ---------- filenameFromServerFileUrl: "." и ".." ----------

    @Test
    fun `имена точка и double-dot отбраковываются в file`() {
        assertEquals("file", filenameFromServerFileUrl("http://h/api/files?path=."))
        assertEquals("file", filenameFromServerFileUrl("http://h/api/files?path=%2E%2E"))
        // Легитимные имена не задеваем.
        assertEquals("..txt", filenameFromServerFileUrl("http://h/api/files?path=..txt"))
        assertEquals("a.b", filenameFromServerFileUrl("http://h/api/files?path=a.b"))
    }

    // ---------- serverFileCacheFilename / shortUrlHash ----------

    @Test
    fun `кэш-имя — суффикс shortHash(url) перед расширением`() {
        val url = "http://h/api/files?ctx=c1&path=a.txt"
        val name = serverFileCacheFilename(url)

        assertTrue(name.startsWith("a-"))
        assertTrue(name.endsWith(".txt"))
        // Хэш — ровно 6 hex-символов между дефисом и точкой.
        val hash = name.substring(name.lastIndexOf('-') + 1, name.lastIndexOf('.'))
        assertEquals(6, hash.length)
        assertTrue(hash.all { it in "0123456789abcdef" })
    }

    @Test
    fun `кэш-имя стабильно для одного URL и различается для разных чатов с тем же именем`() {
        val url1 = "http://h/api/files?ctx=c1&path=b.txt"
        val url2 = "http://h/api/files?ctx=c2&path=b.txt"

        assertEquals(serverFileCacheFilename(url1), serverFileCacheFilename(url1))
        assertNotEquals(serverFileCacheFilename(url1), serverFileCacheFilename(url2))
    }

    @Test
    fun `кэш-имя — точка в начале имени это часть имени, не расширение`() {
        val name = serverFileCacheFilename("http://h/api/files?path=.bashrc")
        assertTrue(name.startsWith(".bashrc-"))
    }

    @Test
    fun `shortUrlHash — детерминирован 6 hex символов`() {
        val h = shortUrlHash("http://h/api/files?ctx=c1&path=a.txt")
        assertEquals(h, shortUrlHash("http://h/api/files?ctx=c1&path=a.txt"))
        assertEquals(6, h.length)
    }

    // ---------- decodeServerFileText ----------

    @Test
    fun `decode — чистый UTF-8 (кириллица и emoji) остаётся UTF-8`() {
        val text = "Привет, мир 🌍 — длинный текст с эмодзи"
        assertEquals(text, decodeServerFileText(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `decode — валидный windows-1251 (не UTF-8) декодируется fallback'ом`() {
        // «Привет» в windows-1251; байты 0xCF..0xF2 — malformed для строгого UTF-8.
        val cp1251 = byteArrayOf(
            0xCF.toByte(), 0xF0.toByte(), 0xE8.toByte(),
            0xE2.toByte(), 0xE5.toByte(), 0xF2.toByte(),
        )
        assertEquals("Привет", decodeServerFileText(cp1251))
    }

    @Test
    fun `decode — битый UTF-8 с высокими байтами не бросает, падает в cp1251`() {
        // 0xC3 0x28 — обрезанная последовательность, 0xFF в UTF-8 недопустим вовсе.
        val broken = byteArrayOf('A'.code.toByte(), 0xC3.toByte(), 0x28, 0xFF.toByte())
        val decoded = decodeServerFileText(broken)
        // cp1251 отображает каждый байт в символ — строка той же длины, без исключения.
        assertEquals(broken.size, decoded.length)
    }

    @Test
    fun `decode — ведущий BOM убирается из результата`() {
        // EF BB BF = UTF-8 BOM: декодируется штатно как U+FEFF, но Leading BOM удаляется.
        val bomA = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'A'.code.toByte())
        assertEquals("A", decodeServerFileText(bomA))
    }

    @Test
    fun `decode — ASCII и пустой вход`() {
        assertEquals("", decodeServerFileText(ByteArray(0)))
        assertEquals("plain ascii", decodeServerFileText("plain ascii".toByteArray()))
    }

    // ---------- isApkUrl: триггер ветки установки в OTHER-просмотрщике ----------

    @Test
    fun `isApkUrl — apk-расширение в basename path-query, в любом регистре`() {
        assertTrue(isApkUrl("http://h/api/files?ctx=c1&path=app/release.apk"))
        assertTrue(isApkUrl("http://h/api/files?path=APP.APK"))
        // Percent-encoded путь тоже определяется (basename берётся из декодированного path).
        assertTrue(isApkUrl("http://h/api/files?ctx=c1&path=app%2Frelease.apk"))
    }

    @Test
    fun `isApkUrl — прочие расширения и мусор дают false`() {
        assertFalse(isApkUrl("http://h/api/files?path=image.png"))
        assertFalse(isApkUrl("http://h/api/files?path=notes.txt"))
        assertFalse(isApkUrl("http://h/api/files?path=noext"))
        assertFalse(isApkUrl("http://h/api/files?path=.bashrc"))
        // Без path-query — точно не apk.
        assertFalse(isApkUrl("http://h/api/files?ctx=c1"))
        // «apk» как часть имени, но не расширение.
        assertFalse(isApkUrl("http://h/api/files?path=my.apkx"))
        assertFalse(isApkUrl("http://h/api/files?path=apk-notes"))
    }

    // ---------- isMarkdownFilename: триггер md-переключателя в TEXT-превью ----------

    @Test
    fun `isMarkdownFilename — md и markdown в любом регистре`() {
        assertTrue(isMarkdownFilename("readme.md"))
        assertTrue(isMarkdownFilename("README.MD"))
        assertTrue(isMarkdownFilename("notes.markdown"))
        assertTrue(isMarkdownFilename("Notes.MARKDOWN"))
        // Из ссылки viewer'а (percent-decode уже внутри filenameFromServerFileUrl).
        assertTrue(isMarkdownFilename(filenameFromServerFileUrl("http://h/api/files?path=docs%2FREADME.md")))
    }

    @Test
    fun `isMarkdownFilename — прочие расширения и краевые случаи дают false`() {
        assertFalse(isMarkdownFilename("a.txt"))
        // .mdx НЕ входит — другой формат.
        assertFalse(isMarkdownFilename("readme.mdx"))
        // Хвостовая точка — пустое расширение.
        assertFalse(isMarkdownFilename("file.md."))
        // Без расширения / dotfile — ведущая точка часть имени.
        assertFalse(isMarkdownFilename("noext"))
        assertFalse(isMarkdownFilename(".bashrc"))
        assertFalse(isMarkdownFilename(".md"))
        assertFalse(isMarkdownFilename(""))
    }
}
