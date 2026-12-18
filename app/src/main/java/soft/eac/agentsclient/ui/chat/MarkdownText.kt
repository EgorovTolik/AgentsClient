package soft.eac.agentsclient.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.rememberMarkdownState
import soft.eac.agentsclient.ui.chat.rows.resolveRelativeMarkdownLinks

/**
 * Базовый URL сервера (http://host[:port]) для резолва относительных картинок/ссылок
 * в markdown. Провайдится в RootApp из сохранённых настроек; пустая строка = резолв выключен.
 */
val LocalServerBaseUrl = staticCompositionLocalOf { "" }

/**
 * Обёртка над mikepenz multiplatform-markdown-renderer (Android + m3).
 *
 * Палитра (results-web-ui.md §7): тёмная схема — код-блоки #0d1117, inline code #1f2937;
 * светлая — soft-slate фон кода (фидбек владельца: тёмный bg + тёмный текст делали
 * inline-code нечитаемым на светлой теме). Картинки: Coil3ImageTransformerImpl с
 * резолвом относительных `/api/files?…` против [LocalServerBaseUrl] и плейсхолдером
 * вместо пустого места при ошибке загрузки.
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
    val base = LocalServerBaseUrl.current
    val resolved = remember(text, base) { resolveRelativeMarkdownLinks(text, base) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val state = rememberMarkdownState(resolved, retainState = true)
    Markdown(
        state,
        colors = markdownColor(
            codeBackground = if (dark) Color(0xFF0D1117) else SoftSlateCodeBgLight,
            inlineCodeBackground = if (dark) Color(0xFF1F2937) else SoftSlateCodeBgLight,
            darkTheme = dark,
        ),
        imageTransformer = ServerImageTransformer,
        modifier = modifier,
    )
}

/** Светлый фон кода: slate-100 (мягче bubble-фона secondaryContainer, читается). */
private val SoftSlateCodeBgLight = Color(0xFFF1F5F9)

/**
 * ImageTransformer поверх Coil3: относительные ссылки резолвятся [resolveRelativeMarkdownLinks]
 * ДО рендера, здесь — только загрузка; при ошибке/загрузке показываем chip-плейсхолдер,
 * а не пустоту (баг «высокий пустой пузырь», фидбек владельца 18 дек).
 */
private object ServerImageTransformer : ImageTransformer {

    @Composable
    override fun transform(link: String): ImageData {
        val context = LocalPlatformContext.current
        val painter = rememberAsyncImagePainter(
            ImageRequest.Builder(context)
                .data(link)
                .size(coil3.size.Size.ORIGINAL)
                .build(),
        )
        val state by painter.state.collectAsState()
        val scheme = MaterialTheme.colorScheme
        return when (state) {
            is AsyncImagePainter.State.Success ->
                ImageData(painter = painter, contentDescription = "Изображение")
            else ->
                ImageData(
                    painter = PlaceholderPainter(
                        background = scheme.surfaceVariant,
                        border = scheme.outline,
                    ),
                    contentDescription = "Изображение недоступно",
                )
        }
    }

    @Composable
    override fun intrinsicSize(painter: Painter): Size = painter.intrinsicSize
}

/** Зеркальный плейсхолдер: скруглённая плашка outline-цвета вместо пустого места. */
private class PlaceholderPainter(
    private val background: Color,
    private val border: Color,
) : Painter() {
    // Compose 1.10+: Painter требует abstract val intrinsicSize + protected onDraw.
    override val intrinsicSize: Size get() = Size(96f, 48f)

    override fun DrawScope.onDraw() {
        val radius = size.minDimension / 2f
        drawRoundRect(color = background, cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius))
        drawRoundRect(
            color = border,
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f),
        )
    }
}