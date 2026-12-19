package soft.eac.agentsclient.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import kotlinx.coroutines.delay

private const val MinScale = 1f
private const val MaxScale = 4f
private const val DoubleTapScale = 3f

/** Авто-скрытие подписи результата сохранения («Сохранено»/ошибка) в lightbox. */
private const val SaveNoticeMs = 3_000L

/**
 * Состояние сохранения картинки в галерею для lightbox (внешнее — живёт в ChatScreen,
 * viewer только рендерит). Переход к [Saved]/[Error] показывает компактную подпись поверх
 * оверлея с auto-dismiss ~3s; [Saving] — индикатор вместо кнопки.
 */
sealed interface GallerySaveUi {
    data object Idle : GallerySaveUi
    data object Saving : GallerySaveUi
    data object Saved : GallerySaveUi
    data class Error(val text: String) : GallerySaveUi
}

/**
 * Композиционное место хранения: калбэк «тап по картинке» провайдится из ChatScreen
 * (открывает [ImageViewer]); дефолт — no-op. Читается трансформером в MarkdownText,
 * чтобы кликабельность attach'илась к ImageData.modifier без проброса через каждый row.
 */
val LocalChatImageTap = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Кликабельная обёртка для ImageData.modifier внутри markdown-трансформера. */
@Composable
fun imageClickModifier(link: String): Modifier {
    val onTap = LocalChatImageTap.current
    return Modifier.clickable(role = Role.Image, onClick = { onTap(link) })
}

/**
 * Детальный просмотр изображений чата поверх контента (фидбек владельца 19 дек; веб-аналог —
 * lightbox в web/src/App.tsx: тап по картинке → полноэкранный оверлей с затемнением).
 *
 * Открытие: тап по картинке в пузыре сообщения — смещение калбэка через [LocalChatImageTap].
 * Жесты: pinch — зум (1×…4×), перетаскивание — панорама (со строгим ограничением пределами
 * увеличенной картинки), двойной тап — 1×↔3×, одиночный тап — сброс зума либо закрытие,
 * если уже 1×. Кнопка «Закрыть» и системная кнопка «назад» закрывают всегда.
 *
 * Сохранение в галерею (фича владельца 19 дек): [canSave] + [onSave] показывают кнопку
 * Download рядом с Close — только для серверных ссылок (токен-гейт паритет: чужие хосты
 * не сохраняем). Дефолт без onSave — кнопка не показывается (как раньше). Клик по
 * IconButton потребляется им самим, родительский detectTapGestures на тап кнопки не
 * срабатывает (waitForUpOrCancellation отменяется при consume — проверить смоком).
 *
 * Загружается тем же Coil-синглтоном, что и инлайн-картинки (OkHttp + X-Token из AppRoot).
 */
@Composable
fun ImageViewer(
    url: String,
    onClose: () -> Unit,
    /** Серверная ссылка (isServerFileUrl) — кнопка «Сохранить в галерею» имеет смысл. */
    canSave: Boolean = false,
    /** Тап по кнопке сохранения; null (дефолт) — кнопка не показывается. */
    onSave: (() -> Unit)? = null,
    /** Внешнее состояние сохранения (ChatScreen): индикатор/подпись результата. */
    saveUi: GallerySaveUi = GallerySaveUi.Idle,
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(MinScale) }
    // Панорама в пикселях экрана (смещение graphicsLayer относительно центра).
    var offset by remember { mutableStateOf(Offset.Zero) }
    val painter = rememberAsyncImagePainter(
        ImageRequest.Builder(context).data(url).size(coil3.size.Size.ORIGINAL).build(),
    )

    // Подпись результата («Сохранено»/ошибка) скрывается через ~3s; новый saveUi — снова видна.
    var saveNoticeDismissed by remember(saveUi) { mutableStateOf(false) }
    LaunchedEffect(saveUi, saveNoticeDismissed) {
        if (!saveNoticeDismissed && (saveUi is GallerySaveUi.Saved || saveUi is GallerySaveUi.Error)) {
            delay(SaveNoticeMs)
            saveNoticeDismissed = true
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                // Pinch-зум + панорама с ограничением смещения пределами картинки.
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(MinScale, MaxScale)
                        scale = nextScale
                        if (nextScale == MinScale) {
                            offset = Offset.Zero
                        } else {
                            // «Лишние» полёта увеличенной картинки с каждой стороны.
                            val maxOffX = (nextScale - 1f) * size.width / 2f
                            val maxOffY = (nextScale - 1f) * size.height / 2f
                            offset = Offset(
                                x = (offset.x + pan.x).coerceIn(-maxOffX, maxOffX),
                                y = (offset.y + pan.y).coerceIn(-maxOffY, maxOffY),
                            )
                        }
                    }
                }
                // Двойной тап — быстрый зум к центру; одиночный — сброс/закрытие.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > MinScale) {
                                scale = MinScale
                                offset = Offset.Zero
                            } else {
                                scale = DoubleTapScale
                            }
                        },
                        onTap = {
                            if (scale > MinScale) {
                                scale = MinScale
                                offset = Offset.Zero
                            } else {
                                onClose()
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painter,
                contentDescription = "Просмотр изображения",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )

            // Кнопки справа сверху: «Сохранить в галерею» (только серверные ссылки,
            // onSave != null) + «Закрыть». IconButton потребляет клик сам — родительский
            // detectTapGestures на тап по кнопке не срабатывает.
            val showSaveButton = canSave && onSave != null
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .systemBarsPadding()
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showSaveButton) {
                    IconButton(
                        onClick = { onSave?.invoke() },
                        enabled = saveUi !is GallerySaveUi.Saving,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                    ) {
                        if (saveUi is GallerySaveUi.Saving) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Icon(
                                Icons.Filled.Download,
                                contentDescription = "Сохранить в галерею",
                                tint = Color.White,
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Закрыть просмотр", tint = Color.White)
                }
            }

            // Компактная подпись результата сохранения поверх оверлея (auto-dismiss ~3s).
            val noticeText = when {
                saveNoticeDismissed -> null
                saveUi is GallerySaveUi.Saved -> "Сохранено в галерею"
                saveUi is GallerySaveUi.Error -> saveUi.text
                else -> null
            }
            if (noticeText != null) {
                Text(
                    text = noticeText,
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 32.dp, start = 24.dp, end = 24.dp)
                        .background(
                            Color.Black.copy(alpha = 0.6f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}
