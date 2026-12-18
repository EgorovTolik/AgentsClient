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
 * Code-блоки НЕ трогаем (ревью 19 дек, A-2): fenced-блоки ```/~~~ и inline-code `…`
 * содержат примеры кода с относительными путями — их переписывание портило бы контент
 * (код в пузыре отличался бы от исходника ассистента). Поэтому текст режется на
 * сегменты, и replace выполняется только по «прозаическим» частям.
 *
 * Чистая функция — покрывается unit-тестами (MarkdownLinksTest).
 */
internal fun resolveRelativeMarkdownLinks(text: String, baseUrl: String): String {
    val base = baseUrl.trim().trimEnd('/')
    if (base.isBlank() || !text.contains("](")) return text

    val lines = text.split('\n')
    val out = StringBuilder(text.length + 32)
    var inFence = false
    for ((i, line) in lines.withIndex()) {
        val isFenceLine = FENCE_MARKER_RE.matches(line)
        // Строка-маркер фенса остаётся как есть и переключает состояние.
        val piece = if (isFenceLine || inFence) line else resolveOutsideCode(line, base)
        if (i > 0) out.append('\n')
        out.append(piece)
        if (isFenceLine) inFence = !inFence
    }
    return out.toString()
}

/** Маркер fenced-блока: ``` или ~~~ с необязательным info-string после. */
private val FENCE_MARKER_RE = Regex("""^ {0,3}(?:```|~~~).*$""")

/** Inline-code span `…` (без переносов строк) — не резолвим его содержимое. */
private val INLINE_CODE_RE = Regex("`[^`\n]*`")

/** Прозаическая строка: replace по всем сегментам вне inline-code. */
private fun resolveOutsideCode(line: String, base: String): String {
    // Отступённые на 4+ пробела / табуляции строки — indented code block (CommonMark):
    // ссылки в них не резолвим (ревью правок, nit).
    if (line.startsWith("    ") || line.startsWith("\t")) return line
    if (!line.contains("](")) return line
    val sb = StringBuilder(line.length + 16)
    var last = 0
    for (m in INLINE_CODE_RE.findAll(line)) {
        sb.append(resolveLinks(line.substring(last, m.range.first), base))
        sb.append(m.value)
        last = m.range.last + 1
    }
    sb.append(resolveLinks(line.substring(last), base))
    return sb.toString()
}

/** `](/…)` c одним ведущим слэшем (не `//host`). */
private val RELATIVE_LINK_RE = Regex("""\]\((/(?!/)[^)\s]*)\)""")

private fun resolveLinks(s: String, base: String): String =
    if (s.contains("](")) RELATIVE_LINK_RE.replace(s) { "]($base${it.groupValues[1]})" } else s
