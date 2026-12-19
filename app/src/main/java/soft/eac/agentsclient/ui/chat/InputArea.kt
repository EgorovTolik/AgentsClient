package soft.eac.agentsclient.ui.chat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import soft.eac.agentsclient.data.model.SkillInfo
import soft.eac.agentsclient.domain.Attachment
import soft.eac.agentsclient.ui.skills.SkillPickerSheet

// ============ Чтение URI → Attachment (общий хелпер пикеров и paste) ============

/** Имя файла из OpenableColumns; фолбэк — lastPathSegment/счётчик. */
private fun displayName(context: Context, uri: Uri, fallbackIndex: Int): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getString(0)
        }
    } catch (_: Exception) {
        // Недоступный provider — фолбэк ниже.
    }
    val seg = uri.lastPathSegment?.substringAfterLast('/')
    return seg?.takeIf { it.isNotBlank() } ?: "file_$fallbackIndex"
}

/**
 * Прочитать Content-Uri'ы в [Attachment] (base64 через android.util.Base64, IO-диск).
 * Ошибочные URI молча пропускаются (runCatching) — как веб-F FileReader на битом файле.
 */
internal suspend fun readUriAttachments(context: Context, uris: List<Uri>): List<Attachment> =
    withContext(Dispatchers.IO) {
        uris.mapIndexedNotNull { i, uri ->
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@mapIndexedNotNull null
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                Attachment(
                    filename = displayName(context, uri, i),
                    base64Content = Base64.encodeToString(bytes, Base64.NO_WRAP),
                    sizeBytes = bytes.size.toLong(),
                    isImage = mime.startsWith("image/"),
                    mimeType = mime,
                )
            }.getOrNull()
        }
    }

// ============ Композер ============

/**
 * Панель ввода сообщения (зеркало web InputArea.tsx + useChatSend; R2 §C.2-2):
 * pill filled-контейнер поля (surfaceVariant, extraLarge radius), авто-раскрытие
 * (56dp → 192dp), Enter = отправка, Shift+Enter = перенос строки; слева — IconButton
 * Icons.Outlined.AttachFile с контекстным меню (изображение/документ/навыки) и M3-BadgedBox
 * счётчика применённых навыков; справа — круглая FilledIconButton Send (primaryContainer),
 * pending — CircularProgressIndicator 16dp ВНУТРИ кнопки (ширина не прыгает);
 * вложения с превью-чипами (image 64dp / файл 📄 имя+размер) и крестиком удаления.
 * Кнопки «paste из буфера» нет (фидбек владельца: «можно убрать — есть обычное поле ввода»).
 *
 * Выбор многострочности на Android упрощён относительно веба: Enter отправляет (софт-клавиатура
 * не различает Shift), многострочный ввод доступен физическим клавиатурам через Shift+Enter
 * и авто-переносом длинного текста — см. onPreviewKeyEvent ниже.
 *
 * @param sentPending идёт ли подтверждение сервера (web sentText-guard: блокирует повторную отправку).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InputArea(
    input: String,
    onInputChange: (String) -> Unit,
    attachments: List<Attachment>,
    onAddAttachments: (List<Attachment>) -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    sentPending: Boolean,
    enabled: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Сообщение…",
    skills: List<SkillInfo> = emptyList(),
    appliedSkills: List<String> = emptyList(),
    onApplySkills: (List<String>) -> Unit = {},
    skillsEnabled: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Тап по полю: гарантированный фокус + поднятие IME (SoftwareKeyboardController).
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    // Меню «📎» и bottom-sheet навыков открываются программно.
    var attachMenuOpen by remember { mutableStateOf(false) }
    var skillsSheetOpen by remember { mutableStateOf(false) }

    // State-based TextFieldState (миграция с deprecated value/onValueChange-перегруза):
    // внешние изменения (очистка после отправки, paste-текст) льём в поле, обратный поток —
    // в onInputChange. LaunchedEffect по key input не зацикливается (равенство строк).
    val textFieldState = rememberTextFieldState()
    LaunchedEffect(input) {
        if (textFieldState.text.toString() != input) textFieldState.setTextAndPlaceCursorAtEnd(input)
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.distinctUntilChanged().collect { onInputChange(it) }
    }

    // Пикеры без accompanist: фото — PickMultipleVisualMedia, файлы — GetMultipleContents.
    val addUris: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) scope.launch { onAddAttachments(readUriAttachments(context, uris)) }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MaxPickCount)
    ) { uris -> addUris(uris) }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris -> addUris(uris) }

    val canSend = enabled && !sentPending && (input.isNotBlank() || attachments.isNotEmpty())

    // Pill filled-контейнер (R2 §C.2-2): surfaceVariant + extraLarge radius (≈28dp —
    // «таблетка» при высоте 56dp); вложения — инсетом над полем внутри контейнера.
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
        // Превью-чипы вложений над полем (web: attachedFiles block).
        if (attachments.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 6.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                attachments.forEachIndexed { i, att ->
                    AttachmentChip(attachment = att, onRemove = { onRemoveAttachment(i) })
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            // Кнопка вложений (AttachFile) с M3-бейджем счётчика применённых навыков.
            Box {
                val attachButton: @Composable () -> Unit = {
                    IconButton(onClick = { attachMenuOpen = true }, enabled = enabled) {
                        Icon(Icons.Outlined.AttachFile, contentDescription = "Прикрепить")
                    }
                }
                if (appliedSkills.isNotEmpty()) {
                    BadgedBox(badge = { Badge { Text("${appliedSkills.size}") } }) { attachButton() }
                } else {
                    attachButton()
                }
                DropdownMenu(
                    expanded = attachMenuOpen,
                    onDismissRequest = { attachMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Изображение") },
                        leadingIcon = { Icon(Icons.Outlined.Image, contentDescription = null) },
                        enabled = enabled,
                        onClick = {
                            attachMenuOpen = false
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Документ") },
                        leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                        enabled = enabled,
                        onClick = {
                            attachMenuOpen = false
                            filePicker.launch("*/*")
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Навыки…") },
                        leadingIcon = { Icon(Icons.Outlined.Bolt, contentDescription = null) },
                        enabled = skillsEnabled,
                        onClick = {
                            attachMenuOpen = false
                            skillsSheetOpen = true
                        },
                    )
                }
            }
            if (skillsSheetOpen) {
                SkillPickerSheet(
                    skills = skills,
                    appliedSkills = appliedSkills,
                    onApply = onApplySkills,
                    onDismiss = { skillsSheetOpen = false },
                )
            }

            // Авто-раскрытие: MultiLine(2..8 строк) растёт с контентом и скроллит внутренне;
            // heightIn 56..192dp — страховка границ (≈ min 3.5rem / max 12rem из веба).
            // Placeholder-оверлей сохранён (декорация-слот BasicTextField-state API эквивалентен).
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = MinFieldHeight, max = MaxFieldHeight),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (input.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.foundation.text.BasicTextField(
                    state = textFieldState,
                    enabled = enabled,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 8),
                    // Enter = отправка; Shift+Enter — не перехватываем (перенос строки).
                    // Тап по полю: явный фокус + поднятие клавиатуры (Initial-pass наблюдатель
                    // не потребляет события — курсор/выделение в тексте работают как обычно).
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.any { it.changedToDownIgnoreConsumed() }) {
                                        focusRequester.requestFocus()
                                        keyboardController?.show()
                                    }
                                }
                            }
                        }
                        .onPreviewKeyEvent { event ->
                            if (event.key == Key.Enter && event.type == KeyEventType.KeyDown && !event.isShiftPressed) {
                                onSend()
                                true
                            } else {
                                false
                            }
                        },
                )
            }

            // Круглая send-кнопка (R2 §C.2-2): primaryContainer/onPrimaryContainer;
            // pending — спиннер 16dp ВНУТРИ кнопки фиксированного 40dp (ширина не прыгает,
            // текста «Отправлено…» больше нет).
            FilledIconButton(
                onClick = onSend,
                enabled = canSend || sentPending,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                if (sentPending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Отправить")
                }
            }
        }
        }
    }
}

private const val MaxPickCount = 10

/** web: min-height 3.5rem / max-height 12rem ≈ 56dp / 192dp. */
private val MinFieldHeight = 56.dp
private val MaxFieldHeight = 192.dp

/** Чип вложения: image — 64dp-превью (Coil data:-Uri), файл — 📄 имя + размер. */
@Composable
private fun AttachmentChip(
    attachment: Attachment,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(modifier) {
        if (attachment.isImage) {
            AsyncImage(
                model = remember(attachment) {
                    "data:${attachment.mimeType};base64,${attachment.base64Content}"
                },
                contentDescription = attachment.filename,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp).background(MaterialTheme.colorScheme.surfaceVariant, shape),
            )
        } else {
            Surface(
                modifier = Modifier.size(width = 96.dp, height = 64.dp),
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Text("📄", fontSize = 16.sp)
                    Text(
                        text = attachment.filename,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatSize(attachment.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // Крестик удаления (web: absolute -top/-right розовая кнопка ✕).
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(20.dp)
                .background(Color(0xFFE11D48), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(onClick = onRemove, modifier = Modifier.size(20.dp)) {
                Text("✕", color = Color.White, fontSize = 10.sp)
            }
        }
    }
}

/** Формат размера как в вебе: Б / КБ / МБ. */
internal fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> "%.1f КБ".format(bytes / 1024.0)
    else -> "%.1f МБ".format(bytes / (1024.0 * 1024.0))
}
