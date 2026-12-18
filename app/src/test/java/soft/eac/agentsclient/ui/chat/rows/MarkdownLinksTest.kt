package soft.eac.agentsclient.ui.chat.rows

import org.junit.Assert.assertEquals
import org.junit.Test

/** Юнит-тесты резолва относительных markdown-ссылок (фидбек владельца: пустые пузыри картинок). */
class MarkdownLinksTest {

    @Test
    fun `относительный API-путь становится абсолютным`() {
        val text = "\n\n![скриншот](/api/files?ctx=2176ca7c&path=attachments%2Fimg.jpg)"
        val out = resolveRelativeMarkdownLinks(text, "http://192.168.0.11:3000")
        assertEquals(
            "\n\n![скриншот](http://192.168.0.11:3000/api/files?ctx=2176ca7c&path=attachments%2Fimg.jpg)",
            out,
        )
    }

    @Test
    fun `хвостовой слэш базы не удваивается`() {
        val out = resolveRelativeMarkdownLinks("![x](/api/config)", "http://host/")
        assertEquals("![x](http://host/api/config)", out)
    }

    @Test
    fun `внешние и протокольно-относительные ссылки не трогаются`() {
        val text = "[a](https://example.com) [b](//cdn.example.com/x.png) [c](file.txt)"
        assertEquals(text, resolveRelativeMarkdownLinks(text, "http://host"))
    }

    @Test
    fun `пустая база — текст без изменений`() {
        val text = "![x](/api/files?a=1)"
        assertEquals(text, resolveRelativeMarkdownLinks(text, ""))
        assertEquals(text, resolveRelativeMarkdownLinks(text, "   "))
    }

    @Test
    fun `несколько картинок резолвятся независимо`() {
        val text = "![]( /x)\n![a](/api/f1) ![b](/api/f2)"
        val out = resolveRelativeMarkdownLinks(text, "http://h")
        // ]( /x) — пробел после скобки вне паттерна (наш regex требует '/' сразу) → не трогаем
        assertEquals("![]( /x)\n![a](http://h/api/f1) ![b](http://h/api/f2)", out)
    }
}