package soft.eac.agentsclient.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.model.rememberMarkdownState

/**
 * Обёртка над mikepenz multiplatform-markdown-renderer (Android + m3).
 *
 * Палитра (results-web-ui.md §7): код-блоки bg #0d1117, inline code bg #1f2937.
 * Ссылки и остальные цвета — дефолтные стили библиотеки (см. отчёт WP-2.2).
 *
 * Стриминг: вызывающая сторона передаёт plain Text во время стрима; markdown-рендер
 * только для завершённых сообщений (решение принято в ТЗ). rememberMarkdownState с
 * retainState = true — предыдущий контент виден пока парсится новый (нет мигания).
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val state = rememberMarkdownState(text, retainState = true)
    Markdown(
        state,
        colors = markdownColor(
            codeBackground = Color(0xFF0D1117),
            inlineCodeBackground = Color(0xFF1F2937),
            darkTheme = true,
        ),
        modifier = modifier,
    )
}
