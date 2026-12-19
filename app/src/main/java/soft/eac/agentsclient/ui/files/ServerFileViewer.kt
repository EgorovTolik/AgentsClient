package soft.eac.agentsclient.ui.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import soft.eac.agentsclient.data.net.ServerFileDownload
import soft.eac.agentsclient.data.net.decodeServerFileText
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.data.net.filenameFromServerFileUrl
import soft.eac.agentsclient.data.net.isApkUrl
import soft.eac.agentsclient.data.net.isMarkdownFilename
import soft.eac.agentsclient.data.net.mimeTypeForFilename
import soft.eac.agentsclient.data.net.serverFileCacheFilename
import soft.eac.agentsclient.ui.chat.MarkdownText
import soft.eac.agentsclient.ui.chat.rows.ServerFileType
import soft.eac.agentsclient.ui.chat.rows.classifyServerFile
import soft.eac.agentsclient.ui.chat.rows.isMonospaceServerFile
import java.io.File

/**
 * Полноэкранный просмотрщик файлов сервера по ссылкам чата
 * (фича владельца 19 дек: «скачивание файлов по ссылкам — всё в рамках приложения,
 * а не переводило в браузер»). Вызывается из ChatScreen для ссылок
 * `/api/files?ctx=…&path=…`, классифицированных как TEXT или OTHER
 * (IMAGE уходит в существующий lightbox [soft.eac.agentsclient.ui.chat.ImageViewer]).
 *
 * Маршрутизация:
 * - TEXT — байты скачиваются [download] ([RestClient.downloadFile], память) и показываются
 *   в SelectionContainer (кодовые расширения — моноширинный шрифт); очень длинные файлы
 *   обрезаются по [MAX_TEXT_CHARS] с подписью;
 * - OTHER — **стримингом на диск** [downloadToDisk] ([RestClient.downloadToFile]:
 *   apk/архивы крупные, копить их в ByteArray рискованно на low-RAM устройствах — OOM,
 *   задача 19 дек) в `cacheDir/file-viewer/<имя>-<хэш-url>.<ext>` (суффикс от URL —
 *   защита от коллизий одинаковых имён между чатами, N8-F2) и открываются системным
 *   просмотрщиком через FileProvider (ACTION_VIEW + MIME + grant-read); при отсутствии
 *   обработчика — сообщение прямо в теле оверлея. Повторная загрузка — перезапись (rwt).
 *
 * Сеть ≠ UI: обе загрузки — инъектированные лямбды (ChatScreen прокидывает
 * RestClient.downloadFile / downloadToFile). Состояния TEXT: Loading / Error (с
 * «Повторить») / CONTENT; состояния OTHER живёт внутри OtherFileContent.
 * Паттерн оверлея — как у ImageViewer: Dialog на весь экран, закрытие по Back/system-back
 * ([Dialog.onDismissRequest]) и кнопке Close.
 */

/** Потолок символов текстового превью: ~1 МБ; дальше — обрезка с подписью. */
private const val MAX_TEXT_CHARS = 1_000_000

/** Состояния загрузки файла в оверлее. */
private sealed interface ViewerState {
    data object Loading : ViewerState
    data class Failed(val message: String) : ViewerState
    data class Ready(val file: ServerFileDownload) : ViewerState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerFileViewer(
    url: String,
    onClose: () -> Unit,
    /** Скачивание байтов в память для TEXT-превью (обвязка RestClient.downloadFile из ChatScreen). */
    download: suspend (String) -> ServerFileDownload,
    /**
     * OTHER: стриминг файла в [target] на диск (обвязка RestClient.downloadToFile из
     * ChatScreen); возвращает размер. Целевой файл строит сам viewer
     * (`cacheDir/file-viewer/<serverFileCacheFilename(url)>`) — пересечений с кэшем нет.
     */
    downloadToDisk: suspend (String, File) -> Long,
) {
    val context = LocalContext.current
    // Имя файла видно в топбаре сразу (до готовности байтов) — из самой ссылки.
    val filename = remember(url) { filenameFromServerFileUrl(url) }
    val fileType = remember(url) { classifyServerFile(url) }
    // md-превью (фича владельца 19 дек): переключатель сырой текст ↔ форматированный вид.
    val isMarkdown = remember(filename) { isMarkdownFilename(filename) }
    // Состояние рендера — по ключу url: md-файлы открываются сразу в форматированном
    // режиме (фича владельца 19 дек: переключатель активен, кнопка показывает «Текст»),
    // не-md файлы остаются в текстовом режиме.
    var rendered by remember(url) { mutableStateOf(isMarkdownFilename(filename)) }
    var reloadTick by remember(url) { mutableStateOf(0) }
    var state by remember(url) { mutableStateOf<ViewerState>(ViewerState.Loading) }

    LaunchedEffect(url, reloadTick) {
        // G-M1: новый цикл загрузки → режим по типу файла (не наследуется от предыдущей
        // загрузки): md — сразу форматированный, не-md — текстовый.
        rendered = isMarkdown
        // OTHER качает и открывает OtherFileContent сам (стриминг на диск, свои состояния).
        if (fileType == ServerFileType.OTHER) return@LaunchedEffect
        state = ViewerState.Loading
        state = try {
            ViewerState.Ready(download(url))
        } catch (t: Throwable) {
            ViewerState.Failed(describeError(t))
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            // Кнопка переключения имеет смысл только для md и только когда текст загружен
            // (в Loading/Error переключать нечего).
            val showRenderToggle = isMarkdown && fileType != ServerFileType.OTHER &&
                state is ViewerState.Ready
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            // TopAppBar MeasurePolicy сам ограничивает title слот шириной
                            // «total − navigationIcon − actions» (verified в 1.4.0), поэтому
                            // достаточно maxLines + ellipsis: длинное имя ужимается точием,
                            // панель переключателя справа не перекрывается.
                            Text(
                                text = filename,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onClose) {
                                Icon(Icons.Filled.Close, contentDescription = "Закрыть просмотр")
                            }
                        },
                        actions = {
                            if (showRenderToggle) {
                                TextButton(
                                    onClick = { rendered = !rendered },
                                ) {
                                    Text(if (rendered) "Текст" else "Формат")
                                }
                            }
                        },
                    )
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    when {
                        fileType == ServerFileType.OTHER -> {
                            OtherFileContent(url = url, downloadToDisk = downloadToDisk)
                        }

                        state is ViewerState.Loading -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        state is ViewerState.Failed -> {
                            val s = state as ViewerState.Failed
                            Column(
                                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = s.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center,
                                )
                                TextButton(onClick = { reloadTick++ }) {
                                    Text("Повторить")
                                }
                            }
                        }

                        else -> {
                            val file = (state as ViewerState.Ready).file
                            TextContent(url = url, file = file, rendered = rendered)
                        }
                    }
                }
            }
        }
    }
}

/**
 * TEXT: декодирование байтов ([decodeServerFileText]: UTF-8, fallback windows-1251) +
 * прокручиваемый контейнер. Два режима (фича владельца 19 дек): текстовый — SelectionContainer,
 * кодовые расширения — FontFamily.Monospace; рендер — [MarkdownText] без SelectionContainer
 * (копипаст markdown не первичен). Обрезка длинных файлов по [MAX_TEXT_CHARS] применяется
 * к строке ДО рендера; поясняющая подпись «обрезано» видна в обоих режимах (N-1).
 */
@Composable
private fun TextContent(url: String, file: ServerFileDownload, rendered: Boolean) {
    val fullText = remember(file.bytes) { decodeServerFileText(file.bytes) }
    val truncated = fullText.length > MAX_TEXT_CHARS
    // Обрезка могла разрезать surrogate pair: если последний символ — high surrogate,
    // сдвигаем границу на один символ назад (иначе невалидный lone surrogate в Text).
    val shown = if (truncated) {
        fullText.substring(0, MAX_TEXT_CHARS).let { cut ->
            if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut
        }
    } else {
        fullText
    }
    // Моноширинный шрифт — только для «кодовых» расширений (txt/md/log — пропорциональный).
    val fontFamily = remember(url) { if (isMonospaceServerFile(url)) FontFamily.Monospace else FontFamily.Default }

    Column(modifier = Modifier.fillMaxSize()) {
        if (truncated) {
            Text(
                text = "Файл длинный — показаны первые $MAX_TEXT_CHARS символов",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // Выделение текста в SelectionContainer не должно конфликтовать с прокруткой.
                .selectableGroup(),
        ) {
            if (rendered) {
                // Форматированный вид: тот же обрезанный текст, без выделения.
                MarkdownText(text = shown, modifier = Modifier.padding(16.dp))
            } else {
                SelectionContainer {
                    Text(
                        text = shown,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamily),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

/** Фазы OTHER-просмотра: стриминг на диск → открытие системным просмотрщиком. */
private sealed interface OtherState {
    /** Идёт потоковая закачка на диск (apk/архивы — крупные). */
    data object Downloading : OtherState

    /** Файл на диске, запущен ACTION_VIEW. */
    data object Opened : OtherState

    /**
     * Ошибка: [message] — текст для пользователя; [fileOnDisk] — файл уже лежит в кэше
     * (тогда «Повторить» только перезапускает открытие без перекачки, иначе — полная
     * перезагрузка; rwt-перезапись накопления не даёт).
     */
    data class Failed(val message: String, val fileOnDisk: Boolean) : OtherState

    /**
     * Apk-ветка: тумблер «Установка неизвестных приложений» не разрешён — установщик
     * отклонил бы ACTION_VIEW ещё до запуска (E PackageUtil на эмуляторе, 19 дек).
     */
    data object NeedsInstallPermission : OtherState
}

/**
 * OTHER: стриминг файла на диск + системный просмотрщик через FileProvider.
 * Закачка — [downloadToDisk] (RestClient.downloadToFile: буфер 64 КБ в куче, cap и
 * очистка частичного файла — на стороне сетлевого слоя; задача 19 дек про OOM на
 * крупном APK). Один запуск на файл (ключ — url), результат — [OtherState].
 *
 * Проверка `canRequestPackageInstalls` нужна только apk-ветке: apk открывается
 * системным установщиком, который на API 26+ блокирует ACTION_VIEW без объявленной
 * отправителем пермиссии REQUEST_INSTALL_PACKAGES и выданного тумблера
 * «неизвестные приложения»; прочим OTHER-типам (архивы, документы…) она не нужна.
 * Preflight выполняется ДО закачки — лишний трафик на гарантированно отклонённый intent.
 * Play-нюанс: публикация приложения с DECLARED этой пермиссии на Google Play требует
 * явного disclosure сценария использования — владелец sideloading'ит APK сам, поэтому
 * дичится только runtime-тумблер, без store-обязательств.
 */
@Composable
private fun OtherFileContent(url: String, downloadToDisk: suspend (String, File) -> Long) {
    val context = LocalContext.current
    val isApk = remember(url) { isApkUrl(url) }
    // Цель закачки: тот же кэш-путь, что и раньше (<cacheDir>/file-viewer/<имя>-<хэш>).
    val target = remember(url) {
        File(File(context.cacheDir, "file-viewer"), serverFileCacheFilename(url))
    }
    // Полный рестарт (закачка + открытие) vs только открытие уже скачанного файла.
    var reloadTick by remember(url) { mutableStateOf(0) }
    var openTick by remember(url) { mutableStateOf(0) }
    var state by remember(url) { mutableStateOf<OtherState>(OtherState.Downloading) }

    LaunchedEffect(url, reloadTick) {
        if (isApk && !context.packageManager.canRequestPackageInstalls()) {
            // Установка неизвестных приложений запрещена — intent не запускаем,
            // показываем приглашение открыть настройки; «Повторить» проверит заново
            // (тумблер мог быть выдан на экране настроек).
            state = OtherState.NeedsInstallPermission
            return@LaunchedEffect
        }
        state = OtherState.Downloading
        try {
            withContext(Dispatchers.IO) { downloadToDisk(url, target) }
            state = runCatching { openInSystemViewer(context, target) }.fold(
                onSuccess = { OtherState.Opened },
                onFailure = { t ->
                    if (t is ActivityNotFoundException) {
                        OtherState.Failed("Нет приложения для открытия файла", fileOnDisk = true)
                    } else {
                        OtherState.Failed(describeError(t), fileOnDisk = true)
                    }
                },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // закачка оборвалась (сеть/cap/timeout) — файл удалён сетевым слоем.
            state = OtherState.Failed(describeError(t), fileOnDisk = false)
        }
    }

    // «Повторить» без перекачки: файл уже в кэше (NoHandler-ветка) — только повторный intent.
    LaunchedEffect(openTick) {
        if (openTick == 0) return@LaunchedEffect
        val s = state
        if (s !is OtherState.Failed || !s.fileOnDisk) return@LaunchedEffect
        // R13 (nit): кэш-файл мог быть вытеснен посреди просмотра — FileProvider позвал бы
        // несуществующий файл и завис; при отсутствии файла — полная перезакачка.
        if (!target.exists()) {
            reloadTick++
            return@LaunchedEffect
        }
        state = runCatching { openInSystemViewer(context, target) }.fold(
            onSuccess = { OtherState.Opened },
            onFailure = { t ->
                if (t is ActivityNotFoundException) {
                    OtherState.Failed("Нет приложения для открытия файла", fileOnDisk = true)
                } else {
                    OtherState.Failed(describeError(t), fileOnDisk = true)
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (val s = state) {
            OtherState.Downloading -> {
                CircularProgressIndicator()
                Text(
                    text = "Загружаем файл…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OtherState.Opened -> Text(
                text = "Файл открыт во внешнем просмотрщике",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            is OtherState.Failed -> {
                Text(
                    text = s.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = { if (s.fileOnDisk) openTick++ else reloadTick++ }) {
                    Text("Повторить")
                }
            }

            OtherState.NeedsInstallPermission -> {
                Text(
                    text = "Чтобы установить этот APK, разрешите AgentsClient " +
                        "установку неизвестных приложений",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = { openUnknownSourcesSettings(context) }) {
                    Text("Открыть настройки")
                }
                // Вернулись с выданным тумблером — «Повторить» перезапустит проверку
                // и, если разрешение есть, закачку + запуск установки.
                TextButton(onClick = { reloadTick++ }) {
                    Text("Повторить")
                }
            }
        }
    }
}

/**
 * Экран системных настроек «Установка неизвестных приложений» для этого приложения.
 * На части прошивок ACTION_MANAGE_UNKNOWN_APP_SOURCES с `package:…` data кидает
 * исключение — запасной вариант без data (общий список настроек).
 */
private fun openUnknownSourcesSettings(context: Context) {
    val withPackage = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
        .setData(Uri.parse("package:${context.packageName}"))
    try {
        context.startActivity(withPackage)
    } catch (_: Exception) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
    }
}

/**
 * ACTION_VIEW скачанного файла через FileProvider. Цель закачки ([target], уже на диске)
 * строится вызывающим ([OtherFileContent]: `cacheDir/file-viewer/<serverFileCacheFilename(url)>`,
 * суффикс от URL защищает от коллизий одинаковых имён между чатами — N8-F2). Бросает
 * [ActivityNotFoundException], если системного обработчика для MIME нет (ловится
 * в [OtherFileContent] и показывается сообщением в теле оверлея).
 */
@Throws(ActivityNotFoundException::class)
private fun openInSystemViewer(
    context: android.content.Context,
    target: File,
): Unit {
    val authority = "${context.packageName}.fileprovider"
    val uri = FileProvider.getUriForFile(context, authority, target)
    val mime = mimeTypeForFilename(target.name)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(intent)
}
