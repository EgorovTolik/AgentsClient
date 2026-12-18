package soft.eac.agentsclient.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import soft.eac.agentsclient.data.model.ArchiveState
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.repo.ArchiveStatus
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.ui.chat.rows.agentColorHex
import soft.eac.agentsclient.ui.nav.Routes
import soft.eac.agentsclient.ui.theme.LocalSemanticColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ============ Чистые функции (без Compose/Android — тестируются на JVM) ============

/**
 * Заголовок дня для группировки контекстов в sidebar.
 * Сегодня → «Сегодня»; предыдущий день → «Вчера»; иначе числовая дата «DD.MM.YYYY».
 * Часы инжектятся через [now] для детерминированных тестов (зеркало FormatTime.kt).
 */
fun fmtDay(
    ts: Long,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (day) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    }
}

/** Группа контекстов одного дня создания (заголовок + элементы в исходном порядке). */
data class ContextDayGroup(val dayLabel: String, val contexts: List<ContextMeta>)

/**
 * Группировка контекстов подряд идущими блоками по дате создания (зеркало Sidebar.tsx:
 * `lastDay`/`dayKey` — заголовок дня перед первым элементом этого дня). Порядок внутри
 * группы сохраняется как в store (сервер шлёт свежие сверху; context_created — prepend),
 * т.е. внутри дня свежее сверху.
 */
fun groupContextsByDay(
    contexts: List<ContextMeta>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<ContextDayGroup> {
    if (contexts.isEmpty()) return emptyList()
    val groups = mutableListOf<MutableList<ContextMeta>>()
    var lastDay: LocalDate? = null
    for (c in contexts) {
        val day = Instant.ofEpochMilli(c.createdAt).atZone(zone).toLocalDate()
        if (day != lastDay) {
            groups.add(mutableListOf())
            lastDay = day
        }
        groups.last().add(c)
    }
    return groups.map { items ->
        ContextDayGroup(dayLabel = fmtDay(items.first().createdAt, now, zone), contexts = items.toList())
    }
}

/**
 * Размер в байтах → человекочитаемая строка с авто-единицей (зеркало format.ts formatBytes):
 * «512 Б», «1,48 КБ», «3,02 МБ»… — до двух знаков после запятой, без хвостовых нулей.
 */
fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes < 0) return ""
    val units = arrayOf("Б", "КБ", "МБ", "ГБ", "ТБ")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.size - 1) {
        v /= 1024
        i++
    }
    val rounded = Math.round(v * 100) / 100.0
    val intPart = rounded.toLong()
    val frac = rounded - intPart
    val sb = StringBuilder(intPart.toString())
    if (frac > 1e-9) {
        // «0.50» → «,5»; «0.04» → «,04» (запятая — разделитель ru-RU).
        val fs = "%.2f".format(frac).removePrefix("0").trimEnd('0')
        if (fs.isNotEmpty()) sb.append(fs)
    }
    return "${sb.toString().replace('.', ',')} ${units[i]}"
}

// ============ Содержимое drawer ============

/**
 * Содержимое navigation-drawer чата (R1: drawer — ТОЛЬКО контексты чата; разделы
 * Агенты/Навыки/Обучение/Настройки переехали в нижний NavigationBar AppRoot):
 * заголовок «Multiagents», секция «Контексты задач» («+ Новый чат» с Add-иконкой),
 * список контекстов, сгруппированных по дням ([groupContextsByDay]), строка контекста —
 * ListItem-паттерн (leading Forum-иконка, selected-фон secondaryContainer, min 56dp,
 * kebab MoreVert-меню: архив/анализ/удаление), inline-rename по двойному тапу;
 * footer-секция «АГЕНТЫ» (свёрнута по умолчанию) — строки на [ListItem].
 *
 * Мутации идут через [AppViewModel] (CliMsg к серверу; стор применит результат из WS).
 *
 * @param onNavigate навигация NavHost ([Routes.*]) — пока только «Общий анализ» (mistakes).
 * @param onCloseDrawer закрыть drawer (тап по контексту / новый чат).
 * @param onToast тост-сообщение (ссылка архива) → Snackbar владельца.
 */
@Composable
fun SidebarContent(
    viewModel: AppViewModel,
    onNavigate: (String) -> Unit,
    onCloseDrawer: () -> Unit,
    onToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val contexts by viewModel.contexts.collectAsStateWithLifecycle()
    val activeCtxId by viewModel.activeCtxId.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val runnings by viewModel.runnings.collectAsStateWithLifecycle()
    val archiveStatuses by viewModel.archiveStatuses.collectAsStateWithLifecycle()
    val contextSizes by viewModel.contextSizes.collectAsStateWithLifecycle()

    // Открытие drawer'а — перечитать размеры контекстов (бейджи размера в строках).
    LaunchedEffect(Unit) { viewModel.refreshContextSizes() }

    // Inline-rename (web useContextRenaming): id переименовываемого + черновик значения.
    var renamingId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }

    // Секция «АГЕНТЫ» в footer свёрнута по умолчанию (фидбек владельца); состояние живёт
    // только пока открыт drawer — это ок по спеке задачи.
    var agentsExpanded by remember { mutableStateOf(false) }

    fun confirmRename() {
        val id = renamingId ?: return
        renamingId = null // гасим до потери фокуса, чтобы onBlur не вызвал повторно
        val name = renameText.trim()
        if (name.isNotEmpty()) viewModel.renameContext(id, name)
    }

    // Подтверждение удаления (web App.tsx: confirm «Удалить контекст "…"?»).
    var deleteTarget by remember { mutableStateOf<ContextMeta?>(null) }

    val agentNameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "—")
    }

    val groups = remember(contexts) { groupContextsByDay(contexts) }

    // Pull-to-refresh списка контекстов: CliMsg.list_contexts → сервер шлёт полный `contexts`.
    // Пока сервер не рассылает context_created другим сокетам (спека в
    // docs/server-proposals/context-created-broadcast.md), это ручной способ синка.
    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        // ---------- Шапка (навигация разделов переехала в bottom-бар — R1) ----------
        Column(Modifier.padding(16.dp)) {
            Text("Multiagents", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                text = "мультиагентная система на pi",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // ---------- Список контекстов ----------
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "КОНТЕКСТЫ ЗАДАЧ",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            // «+ Новый чат» — TextButton с leadingIcon Add (R1: вместо текстового «+»).
            TextButton(onClick = {
                viewModel.createChat()
                onCloseDrawer()
            }) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("Новый чат")
            }
        }

        if (contexts.isEmpty()) {
            Text(
                text = "Нет контекстов — создай первый, чтобы начать",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        } else {
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    if (!refreshing) {
                        refreshing = true
                        viewModel.refreshContexts()
                        viewModel.refreshContextSizes()
                        refreshScope.launch {
                            delay(600)
                            refreshing = false
                        }
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                groups.forEach { group ->
                    item(key = "day-${group.contexts.first().id}") {
                        Text(
                            text = group.dayLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(group.contexts, key = { it.id }) { ctx ->
                        ContextRow(
                            ctx = ctx,
                            isActive = ctx.id == activeCtxId,
                            runningAgentId = runnings[ctx.id],
                            agentNameOf = agentNameOf,
                            archiveStatus = archiveStatuses[ctx.id],
                            sizeBytes = contextSizes[ctx.id],
                            renaming = renamingId == ctx.id,
                            renameText = renameText,
                            onSelect = {
                                viewModel.selectContext(ctx.id)
                                onCloseDrawer()
                            },
                            onStartRename = {
                                renamingId = ctx.id
                                renameText = ctx.name
                            },
                            onRenameChange = { renameText = it },
                            onRenameConfirm = ::confirmRename,
                            onPrepareArchive = { viewModel.prepareArchive(ctx.id) },
                            onDownloadArchive = {
                                val url = archiveStatuses[ctx.id]?.url
                                if (url != null) onToast("Архив: $url") else viewModel.prepareArchive(ctx.id)
                            },
                            // WP-6.2: «Общий анализ» → MistakesPage-экран (web: #/mistakes/:ctxId).
                            onGeneralAnalysis = { onNavigate(Routes.mistakes(ctx.id)) },
                            onDeleteRequest = { deleteTarget = ctx },
                        )
                    }
                }
            }
            } // PullToRefreshBox
        }

        // ---------- Footer: агенты (сворачиваемый, collapsed по умолчанию) ----------
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { agentsExpanded = !agentsExpanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "АГЕНТЫ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = if (agentsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (agentsExpanded) "Свернуть список агентов" else "Развернуть список агентов",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (agentsExpanded) {
                // Строки-агенты — ListItem-паттерн: цветной id-бейдж + имя (web agentColor).
                agents.forEach { agent ->
                    ListItem(
                        leadingContent = {
                            // Бейдж id с цветной рамкой (web: agentColor(a.id) → border-*-500).
                            val c = Color(agentColorHex(agent.id))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .border(width = 1.dp, color = c, shape = RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(text = agent.id, fontSize = 10.sp, color = c, maxLines = 1)
                            }
                        },
                        headlineContent = {
                            Text(
                                text = agent.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }
    }

    // Confirm-диалог удаления контекста.
    deleteTarget?.let { ctx ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить контекст?") },
            text = { Text("Удалить контекст «${ctx.name}»? Действие необратимо.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteContext(ctx.id)
                    deleteTarget = null
                }) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Отмена") }
            },
        )
    }
}

/**
 * Строка контекста — ListItem-стиль (web Sidebar.tsx: кнопка выбора + индикатор архива +
 * ⋮-меню): leading Forum-иконка, selected-состояние = фон secondaryContainer (pill 16dp),
 * min-высота строки 56dp (tap-target ≥48dp). Одиночный тап по текстовой зоне — выбор;
 * двойной — inline-rename. Kebab — IconButton MoreVert (дефолт 48dp).
 */
@Composable
private fun ContextRow(
    ctx: ContextMeta,
    isActive: Boolean,
    runningAgentId: String?,
    agentNameOf: (String?) -> String,
    archiveStatus: ArchiveStatus?,
    sizeBytes: Long?,
    renaming: Boolean,
    renameText: String,
    onSelect: () -> Unit,
    onStartRename: () -> Unit,
    onRenameChange: (String) -> Unit,
    onRenameConfirm: () -> Unit,
    onPrepareArchive: () -> Unit,
    onDownloadArchive: () -> Unit,
    onGeneralAnalysis: () -> Unit,
    onDeleteRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }

    // Пульс активной цепочки (web animate-pulse); цвет точки — цвет активного агента строки.
    val dotColor = Color(agentColorHex(ctx.activeAgentId))
    val pulseTransition = rememberInfiniteTransition(label = "ctxPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "ctxPulseAlpha",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            // Selected-pill: фон secondaryContainer + primary-tint leading-иконки (M3 ListItem-selected).
            .background(if (isActive) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Forum,
            contentDescription = null,
            tint = if (isActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(start = 12.dp, end = 4.dp),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                // Тап-детектор только на текстовой колонке — кнопки архива/меню справа не перехватываются.
                .pointerInput(renaming, ctx.id) {
                    if (!renaming) {
                        detectTapGestures(
                            onTap = { onSelect() },
                            onDoubleTap = { onStartRename() },
                        )
                    }
                }
                .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        ) {
            if (renaming) {
                val focusRequester = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    try { focusRequester.requestFocus() } catch (_: IllegalStateException) { /* поле ещё не прикреплено */ }
                }
                TextField(
                    value = renameText,
                    onValueChange = onRenameChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onRenameConfirm() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusEvent { e ->
                        // Потеря фокуса — подтверждение (зеркало web onBlur → onRenameConfirm).
                        if (!e.isFocused) onRenameConfirm()
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                        unfocusedIndicatorColor = MaterialTheme.colorScheme.outline,
                    ),
                )
            } else {
                Text(
                    text = ctx.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Точка агента строки; emerald-пульс когда цепочка контекста запущена.
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .graphicsLayer { alpha = if (runningAgentId != null) pulseAlpha else 1f }
                            .background(dotColor, CircleShape),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = agentNameOf(ctx.activeAgentId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (ctx.handoffs.isNotEmpty()) {
                        Text(
                            text = "· ${ctx.handoffs.size} передач",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    if (sizeBytes != null && sizeBytes > 0) {
                        Text(
                            text = "· ${formatBytes(sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                }
                // Время создания HH:MM (web Sidebar.tsx: fmtClock(c.createdAt); дата — в заголовке дня).
                Text(
                    text = formatClock(ctx.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }

        // ---------- Индикатор архива / ⋮-меню (R1: Material Icons вместо emoji-глифов) ----------
        val semantic = LocalSemanticColors.current
        when (archiveStatus?.state) {
            ArchiveState.QUEUED, ArchiveState.PREPARING -> CircularProgressIndicator(
                modifier = Modifier
                    .size(14.dp)
                    .padding(horizontal = 4.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            ArchiveState.READY -> IconButton(onClick = onDownloadArchive) {
                Icon(
                    imageVector = Icons.Filled.ArrowDownward,
                    contentDescription = "Скачать готовый архив",
                    tint = semantic.run,
                    modifier = Modifier.size(20.dp),
                )
            }

            ArchiveState.ERROR -> Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = "Ошибка архивации",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 6.dp).size(18.dp),
            )

            null -> Unit
        }

        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "Меню контекста",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Скачать архив") },
                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                    onClick = { menuOpen = false; onPrepareArchive() },
                )
                DropdownMenuItem(
                    text = { Text("Общий анализ") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    onClick = { menuOpen = false; onGeneralAnalysis() },
                )
                DropdownMenuItem(
                    text = { Text("Удалить", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = { menuOpen = false; onDeleteRequest() },
                )
            }
        }
    }
}