package soft.eac.agentsclient.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest

private const val MinScale = 1f
private const val MaxScale = 4f
private const val DoubleTapScale = 3f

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
 * Загружается тем же Coil-синглтоном, что и инлайн-картинки (OkHttp + X-Token из AppRoot).
 */
@Composable
fun ImageViewer(url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(MinScale) }
    // Панорама в пикселях экрана (смещение graphicsLayer относительно центра).
    var offset by remember { mutableStateOf(Offset.Zero) }
    val painter = rememberAsyncImagePainter(
        ImageRequest.Builder(context).data(url).size(coil3.size.Size.ORIGINAL).build(),
    )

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

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .systemBarsPadding()
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть просмотр", tint = Color.White)
            }
        }
    }
}
