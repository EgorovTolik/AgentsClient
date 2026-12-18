package soft.eac.agentsclient.ui.chat.rows

/**
 * Резолв относительных ссылок/картинок markdown против базы сервера.
 *
 * Сервер multiagents отдаёт картинки в сообщениях относительными путями
 * (`![скриншот](/api/files?ctx=…&path=…)`); Coil/OkHttp без базового URL такое не
 * загрузят — в пузыре оставалась пустота (фидбек владельца, 18 дек). Здесь ссылки
 * вида `](/api/…)` приводятся к абсолютным `](http://host/api/…)`. Протокольно-относительные
 * `](//host/…)` и внешние `](https://…)` не трогаем.
 *
 * Чистая функция — покрывается unit-тестами (MarkdownLinksTest).
 */
internal fun resolveRelativeMarkdownLinks(text: String, baseUrl: String): String {
    val base = baseUrl.trim().trimEnd('/')
    if (base.isBlank() || !text.contains("](")) return text
    return RELATIVE_LINK_RE.replace(text) { m ->
        "]($base${m.groupValues[1]})"
    }
}

/** `](/…)` c одним ведущим слэшем (не `//host`). */
private val RELATIVE_LINK_RE = Regex("""\]\((/(?!/)[^)\s]*)\)""")