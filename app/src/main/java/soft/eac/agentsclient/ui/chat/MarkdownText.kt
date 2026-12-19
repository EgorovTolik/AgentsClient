package soft.eac.agentsclient.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.ReferenceLinkHandlerImpl
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.findChildOfType
import soft.eac.agentsclient.ui.chat.rows.isServerFileUrl
import soft.eac.agentsclient.ui.chat.rows.resolveRelativeMarkdownLinks

/**
 * Базовый URL сервера (http://host[:port]) для резолва относительных картинок/ссылок
 * в markdown. Провайдится в RootApp из сохранённых настроек; пустая строка = резолв выключен.
 */
val LocalServerBaseUrl = staticCompositionLocalOf { "" }

/**
 * Калбэк «тап по ссылке на файл сервера» (/api/files?…) — провайдится из ChatScreen
 * (маршрутизация IMAGE → lightbox, TEXT → текстовый оверлей, OTHER → FileProvider;
 * фича владельца 19 дек: файлы по ссылкам чата внутри приложения). Дефолт — no-op.
 */
val LocalServerFileOpen = staticCompositionLocalOf<(String) -> Unit> { {} }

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
 * только для завершённых сообщений (решение принято в ТЗ).
 *
 * Парсинг — СИНХРОННЫЙ с LRU-кэшем (фидбек владельца 19 дек): библиотечный
 * rememberMarkdownState парсит на Dispatchers.Default через LaunchedEffect, поэтому
 * каждая строка, которая возвращается в композицию LazyColumn (быстрый скролл
 * истории), сначала рендерилась пустой и «доедала» после прихода AST — задержка
 * и пересчёт раскладок. Пузыри чата малы (~несколько КБ), синхронный парсинг в
 * composition дешевле асинхронного «мигания»; повторные входы в строку истерию
 * кэша [parsedMarkdownCache] — без парсинга вовсе.
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val base = LocalServerBaseUrl.current
    val resolved = remember(text, base) { resolveRelativeMarkdownLinks(text, base) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val state = remember(resolved) { parsedMarkdownCache.getOrParse(resolved) }
    // Перехват кликов по ссылкам (фича владельца 19 дек: файлы по ссылкам чата):
    // дефолтный linkInteractionListener библиотеки зовёт LocalUriHandler.openUri →
    // системный ACTION_VIEW → браузер. Подменяем handler: ссылки /api/files?… уходят
    // в LocalServerFileOpen (внутри приложения), прочие зеркалируют ACTION_VIEW.
    CompositionLocalProvider(LocalUriHandler provides serverFileAwareUriHandler()) {
        Markdown(
            state,
            colors = markdownColor(
                codeBackground = if (dark) Color(0xFF0D1117) else SoftSlateCodeBgLight,
                inlineCodeBackground = if (dark) Color(0xFF1F2937) else SoftSlateCodeBgLight,
                darkTheme = dark,
            ),
            imageTransformer = ServerImageTransformer,
            typography = chatTypography(),
            modifier = modifier,
        )
    }
}

/**
 * UriHandler с перехватом ссылок серверных файлов ([isServerFileUrl] против
 * [LocalServerBaseUrl]): серверные — в [LocalServerFileOpen], внешние — прежний
 * ACTION_VIEW через локальный контекст (ActivityNotFoundException проглатываем —
 * зеркало поведения дефолтного handler'а библиотеки, без краша).
 */
@Composable
private fun serverFileAwareUriHandler(): UriHandler {
    val context = LocalContext.current
    val base = LocalServerBaseUrl.current
    val fileOpen = LocalServerFileOpen.current
    return remember(context, base, fileOpen) { object : UriHandler {
        override fun openUri(uri: String) {
            if (isServerFileUrl(uri, base)) {
                fileOpen(uri)
                return
            }
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
            }.onFailure { t ->
                // Нет обработчика для схемы/URI — молча пропускаем (как дефолт библиотеки).
                android.util.Log.d("MarkdownText", "openUri failed for $uri: ${t.message}")
            }
        }
    } }
}

/**
 * LRU-кэш синхронно распарсенных markdown-состояний (ключ — резолвнутый текст).
 * Пузыри чата малы, поэтому парсинг выполняется в composition (главный поток);
 * кэш убирает повторные парсинги при скролле туда-обратно. Предел 96 записей
 * (~AST от пары десятков сообщений) ограничивает память.
 */
private object parsedMarkdownCache {
    private const val MAX_ENTRIES = 96

    private val parser = MarkdownParser(GFMFlavourDescriptor())

    // accessOrder=true + removeEldestEntry — классический LRU на synchronized LinkedHashMap
    // (доступ только из composition'а, лок — дешёвая страховка для стриминговых перерисовок).
    private val map = object : LinkedHashMap<String, State>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, State>): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized
    fun getOrParse(text: String): State {
        map[text]?.let { return it }
        val state = try {
            val node = parser.buildMarkdownTreeFromString(text)
            val links = mutableMapOf<String, String?>()
            collectLinkDefinitions(links, node, text)
            val handler = ReferenceLinkHandlerImpl()
            links.forEach { (label, destination) -> handler.store(label, destination) }
            State.Success(node = node, content = text, linksLookedUp = true, referenceLinkHandler = handler)
        } catch (t: Throwable) {
            // Кэшируем и ошибки — повторный вход в строку не должен парсить заново.
            State.Error(result = t)
        }
        map[text] = state
        return state
    }
}

/**
 * Сборка ссылок из AST — зеркало internal lookupLinkDefinition библиотеки
 * (LINK_DEFINITION / INLINE_LINK / AUTOLINK): [ReferenceLinkHandler] нужен
 * рендеру reference-style ссылок и картинок `![alt][id]`.
 */
private fun collectLinkDefinitions(
    store: MutableMap<String, String?>,
    node: ASTNode,
    content: CharSequence,
) {
    var linkOnly = false
    val linkLabel = when (node.type) {
        MarkdownElementTypes.LINK_DEFINITION ->
            node.findChildOfType(MarkdownElementTypes.LINK_LABEL)?.getUnescapedTextInNode(content)
        MarkdownElementTypes.INLINE_LINK ->
            node.findChildOfType(MarkdownElementTypes.LINK_TEXT)?.getUnescapedTextInNode(content)
        MarkdownElementTypes.AUTOLINK -> {
            linkOnly = true
            (node.children.firstOrNull { it.type.name == MarkdownElementTypes.AUTOLINK.name }
                ?: node).getUnescapedTextInNode(content)
        }
        else -> null
    }
    if (linkLabel != null) {
        val destination = if (linkOnly) {
            linkLabel
        } else {
            node.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)?.getUnescapedTextInNode(content)
        }
        store[linkLabel] = destination
    }
    node.children.forEach { collectLinkDefinitions(store, it, content) }
}

/**
 * Типографика чатовых пузырей: дефолт библиотеки вешает заголовки на M3 display-стили
 * (h1=57sp, h2=45sp) — в узком пузыре это «очень большие» заголовки (фидбек владельца
 * 19 дек). Масштабируем иерархию в 2× вниз до headline/title-диапазона: заголовки
 * остаются заметнее bodyLarge, но не ломают верстку сообщения.
 */
@Composable
private fun chatTypography(): com.mikepenz.markdown.model.MarkdownTypography {
    val t = MaterialTheme.typography
    return markdownTypography(
        h1 = t.headlineMedium.copy(fontWeight = FontWeight.Bold),   // 28sp (было displayLarge 57)
        h2 = t.headlineSmall.copy(fontWeight = FontWeight.Bold),    // 24sp (было displayMedium 45)
        h3 = t.titleLarge.copy(fontWeight = FontWeight.Bold),       // 22sp (было displaySmall 36)
        h4 = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),  // 16sp (было headlineMedium 28)
        h5 = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),   // 14sp (было headlineSmall 24)
        h6 = t.bodyLarge.copy(fontWeight = FontWeight.Bold),        // 16sp bold (было titleLarge 22)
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
        val density = LocalDensity.current
        val dp = density.density * density.fontScale
        // Декодный лимит в ленте (ревью 19 дек №7): Size.ORIGINAL держал в памяти картинку
        // в полном разрешении на каждый пузырь. Cap ≈ ширина экрана ×1.25 (пузырь ≤85% ширины),
        // FIT сохраняет пропорции; детальный просмотр (ImageViewer) по-прежнему ORIGINAl.
        val screenWidthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
        val capW = (screenWidthPx * 1.25f).toInt().coerceAtLeast(480)
        val painter = rememberAsyncImagePainter(
            ImageRequest.Builder(context)
                .data(link)
                .size(coil3.size.Size(capW, capW * 3 / 2))
                .scale(coil3.size.Scale.FIT)
                .precision(coil3.size.Precision.INEXACT)
                .build(),
        )
        val state by painter.state.collectAsState()
        val scheme = MaterialTheme.colorScheme
        return when (state) {
            is AsyncImagePainter.State.Success ->
                ImageData(
                    painter = painter,
                    // Тап по картинке → детальный просмотр (фидбек владельца 19 дек).
                    modifier = imageClickModifier(link),
                    contentDescription = "Изображение",
                )
            // Ошибка загрузки — явный плейсхолдер с подписью, чтобы пустое место не
            // принимали за «картинка ещё грузится» (фидбек владельца 19 дек).
            is AsyncImagePainter.State.Error ->
                ImageData(
                    painter = ErrorPlaceholderPainter(
                        background = scheme.surfaceVariant,
                        border = scheme.outline,
                        foreground = scheme.onSurfaceVariant,
                        dp = dp,
                    ),
                    contentDescription = "Ошибка загрузки изображения",
                )
            // Промежуточная загрузка — прежняя нейтральная плашка-место.
            else ->
                ImageData(
                    painter = PlaceholderPainter(
                        background = scheme.surfaceVariant,
                        border = scheme.outline,
                    ),
                    contentDescription = "Загрузка изображения",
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

/**
 * Плейсхолдер ошибки загрузки: рамка + glyph «битая картинка» (прямоугольник с трещиной
 * и «солнцем») + подпись «Не удалось загрузить изображение». Явная семантика ошибки —
 * фидбек владельца 19 дек (пустая пилюля читалась как «ещё грузится»). Все размеры
 * масштабируются [dp] (density×fontScale), т.к. Painter живёт вне @Composable-контекста.
 */
private class ErrorPlaceholderPainter(
    private val background: Color,
    private val border: Color,
    private val foreground: Color,
    private val dp: Float,
) : Painter() {
    override val intrinsicSize: Size get() = Size(300f * dp, 84f * dp)

    override fun DrawScope.onDraw() {
        val corner = 12f * dp
        drawRoundRect(color = background, cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner))
        drawRoundRect(
            color = border,
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f * dp),
        )

        // Подпись по центру; при переполнении — ужимаем кегль под ширину плашки.
        val label = "Не удалось загрузить изображение"
        val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12.5f * dp
            color = foreground.toArgb()
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        var textWidth = textPaint.measureText(label)
        val maxTextWidth = size.width - 24f * dp
        if (textWidth > maxTextWidth) {
            textPaint.textSize *= maxTextWidth / textWidth
            textWidth = textPaint.measureText(label)
        }

        // Блок «glyph + подпись» центрируется по вертикали.
        val glyphW = 30f * dp
        val glyphH = 24f * dp
        val gap = 6f * dp
        val textHeight = -textPaint.ascent() + textPaint.descent()
        val blockTop = (size.height - glyphH - gap - textHeight) / 2f
        val centerX = size.width / 2f
        val glyphLeft = centerX - glyphW / 2f
        val glyphTop = blockTop

        // Glyph: рамка-«фотография», солнце-кружок и трещина зигзагом через центр.
        val framePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 1.8f * dp
            color = foreground.toArgb()
        }
        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas
            canvas.drawRect(glyphLeft, glyphTop, glyphLeft + glyphW, glyphTop + glyphH, framePaint)
            val sunX = glyphLeft + glyphW * 0.72f
            val sunY = glyphTop + glyphH * 0.3f
            canvas.drawCircle(sunX, sunY, 2.2f * dp, framePaint)
            // Трещина: от верхнего левого угла вниз к центру и далее к нижнему правому.
            val crack = android.graphics.Path().apply {
                moveTo(glyphLeft, glyphTop)
                lineTo(glyphLeft + glyphW * 0.45f, glyphTop + glyphH * 0.55f)
                lineTo(glyphLeft + glyphW * 0.62f, glyphTop + glyphH * 0.45f)
                lineTo(glyphLeft + glyphW, glyphTop + glyphH)
            }
            canvas.drawPath(crack, framePaint)
        }

        val baseline = glyphTop + glyphH + gap - textPaint.ascent()
        drawIntoCanvas { composeCanvas ->
            composeCanvas.nativeCanvas.drawText(label, centerX, baseline, textPaint)
        }
    }
}
