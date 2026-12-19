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
import soft.eac.agentsclient.data.net.mimeTypeForFilename
import soft.eac.agentsclient.data.net.serverFileCacheFilename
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
 * - TEXT — байты декодируются (UTF-8 с fallback windows-1251, [decodeServerFileText])
 *   и показываются в SelectionContainer
 *   (кодовые расширения — моноширинный шрифт); очень длинные файлы обрезаются
 *   по [MAX_TEXT_CHARS] с подписью;
 * - OTHER — байты сохраняются в `cacheDir/file-viewer/<имя>-<хэш-url>.<ext>`
 *   (суффикс от URL — защита от коллизий одинаковых имён между чатами, N8-F2)
 *   и открываются системным просмотрщиком через FileProvider (ACTION_VIEW + MIME + grant-read);
 *   при отсутствии обработчика — сообщение прямо в теле оверлея.
 *
 * Загрузка — через инъектированную [download]-функцию (ChatScreen прокидывает
 * RestClient.downloadFile: сетевой слой ≠ UI). Состояния: Loading / Error (с
 * «Повторить») / CONTENT. Паттерн оверлея — как у ImageViewer: Dialog на весь экран,
 * закрытие по Back/system-back ([Dialog.onDismissRequest]) и кнопке Close.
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
    /** Скачивание байтов по абсолютной ссылке (обвязка RestClient.downloadFile из ChatScreen). */
    download: suspend (String) -> ServerFileDownload,
) {
    val context = LocalContext.current
    // Имя файла видно в топбаре сразу (до готовности байтов) — из самой ссылки.
    val filename = remember(url) { filenameFromServerFileUrl(url) }
    var reloadTick by remember(url) { mutableStateOf(0) }
    var state by remember(url) { mutableStateOf<ViewerState>(ViewerState.Loading) }

    LaunchedEffect(url, reloadTick) {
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
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(filename, maxLines = 1, softWrap = false) },
                        navigationIcon = {
                            IconButton(onClick = onClose) {
                                Icon(Icons.Filled.Close, contentDescription = "Закрыть просмотр")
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
                    when (val s = state) {
                        ViewerState.Loading -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        is ViewerState.Failed -> {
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

                        is ViewerState.Ready -> {
                            val type = remember(s.file.filename, url) { classifyServerFile(url) }
                            if (type == ServerFileType.OTHER) {
                                OtherFileContent(url = url, download = s.file)
                            } else {
                                TextContent(url = url, file = s.file)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * TEXT: декодирование байтов ([decodeServerFileText]: UTF-8, fallback windows-1251) +
 * прокручиваемый SelectionContainer. Кодовые расширения — FontFamily.Monospace; обрезка
 * длинных файлов по [MAX_TEXT_CHARS] с поясняющей подписью.
 */
@Composable
private fun TextContent(url: String, file: ServerFileDownload) {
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

/** Результат попытки системного открытия OTHER-файла. */
private sealed interface OpenResult {
    data object Opened : OpenResult

    /** Обработчика для MIME нет — сообщаем прямо в теле оверлея. */
    data class NoHandler(val message: String) : OpenResult

    /**
     * Apk-ветка: тумблер «Установка неизвестных приложений» не разрешён — установщик
     * отклонил бы ACTION_VIEW ещё до запуска (E PackageUtil на эмуляторе, 19 дек).
     */
    data object NeedsInstallPermission : OpenResult
}

/**
 * OTHER: сохранение байтов в кэш + системный просмотрщик через FileProvider.
 * Один вызов на файл (ключ — identity байтов через filename+size), результат —
 * [OpenResult]: при отсутствии обработчика показываем сообщение в CONTENT-зоне
 * (snackbar-хоста у оверлея нет — по минимально допустимому варианту ТЗ).
 *
 * Проверка `canRequestPackageInstalls` нужна только apk-ветке: apk открывается
 * системным установщиком, который на API 26+ блокирует ACTION_VIEW без объявленной
 * отправителем пермиссии REQUEST_INSTALL_PACKAGES и выданного тумблера
 * «неизвестные приложения»; прочим OTHER-типам (архивы, документы…) она не нужна.
 * Play-нюанс: публикация приложения с DECLARED этой пермиссии на Google Play требует
 * явного disclosure сценария использования — владелец sideloading'ит APK сам, поэтому
 * дичится только runtime-тумблер, без store-обязательств.
 */
@Composable
private fun OtherFileContent(url: String, download: ServerFileDownload) {
    val context = LocalContext.current
    val isApk = remember(url) { isApkUrl(url) }
    var openTick by remember { mutableStateOf(0) }
    var result by remember { mutableStateOf<OpenResult?>(null) }
    // Повторная попытка «открыть» — по тапу; старт автоматически после загрузки.
    LaunchedEffect(url, download.filename, download.bytes.size, openTick) {
        if (isApk && !context.packageManager.canRequestPackageInstalls()) {
            // Установка неизвестных приложений запрещена — intent не запускаем,
            // показываем приглашение открыть настройки; «Повторить» проверит заново
            // (тумблер мог быть выдан на экране настроек).
            result = OpenResult.NeedsInstallPermission
            return@LaunchedEffect
        }
        result = withContext(Dispatchers.IO) {
            runCatching { openInSystemViewer(context, url, download) }
                .fold(
                    onSuccess = { OpenResult.Opened },
                    onFailure = { t ->
                        if (t is ActivityNotFoundException) {
                            OpenResult.NoHandler("Нет приложения для открытия файла")
                        } else {
                            OpenResult.NoHandler(describeError(t))
                        }
                    },
                )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (val r = result) {
            null -> Text(
                text = "Открываем файл…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OpenResult.Opened -> Text(
                text = "Файл открыт во внешнем просмотрщике",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            is OpenResult.NoHandler -> {
                Text(
                    text = r.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                // Файл уже в кэше — повтор имеет смысл, если обработчик поставили.
                TextButton(onClick = { openTick++ }) {
                    Text("Повторить")
                }
            }

            OpenResult.NeedsInstallPermission -> {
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
                // и, если разрешение есть, запуск установки.
                TextButton(onClick = { openTick++ }) {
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
 * Копирование байтов в `cacheDir/file-viewer/<имя>-<хэш-url>.<ext>` + ACTION_VIEW через
 * FileProvider. Суффикс [serverFileCacheFilename] защищает от коллизий одинаковых имён
 * между чатами (a/b.txt vs c/b.txt). Бросает [ActivityNotFoundException], если системного
 * обработчика для MIME нет (ловится в [OtherFileContent]).
 */
@Throws(ActivityNotFoundException::class)
private fun openInSystemViewer(
    context: android.content.Context,
    url: String,
    file: ServerFileDownload,
): Unit {
    val dir = File(context.cacheDir, "file-viewer").apply { mkdirs() }
    val target = File(dir, serverFileCacheFilename(url))
    target.writeBytes(file.bytes)

    val authority = "${context.packageName}.fileprovider"
    val uri = FileProvider.getUriForFile(context, authority, target)
    val mime = mimeTypeForFilename(target.name)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(intent)
}
