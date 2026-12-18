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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import soft.eac.agentsclient.ui.theme.Emerald400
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
 * Содержимое navigation-drawer — зеркало web/src/components/Sidebar.tsx: шапка «Multiagents»
 * с ссылками навигации, «+ Новый чат», список контекстов, сгруппированных по дням создания
 * ([groupContextsByDay]); строка контекста — имя, точка-пульс активного агента, счётчик передач,
 * время создания, размер и статус архива; kebab-меню (архив/анализ/удаление); inline-rename по
 * двойному тапу; footer со списком агентов и цветными id-бейджами.
 *
 * Мутации идут через [AppViewModel] (CliMsg к серверу; стор применит результат из WS).
 *
 * @param onNavigate навигация NavHost ([Routes.*]).
 * @param onCloseDrawer закрыть drawer (тап по контексту / навигация / новый чат).
 * @param onToast тост-сообщение (ссылка архива, заглушки экранов) → Snackbar владельца.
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

    Column(modifier = modifier.fillMaxSize()) {
        // ---------- Шапка ----------
        Column(Modifier.padding(16.dp)) {
            Text("Multiagents", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                text = "мультиагентная система на pi",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            SidebarNavButton(icon = "🤖", label = "Редактор агентов", onClick = { onNavigate(Routes.AGENTS) })
            Spacer(Modifier.height(8.dp))
            // Обучение (WP-6.1): в web-сайдбаре прямой ссылки на #/training нет — вход шёл из
            // редактора агентов; на Android добавлена явная кнопка навигации рядом.
            SidebarNavButton(icon = "🎓", label = "Обучение", onClick = { onNavigate(Routes.TRAINING) })
            Spacer(Modifier.height(8.dp))
            SidebarNavButton(icon = "⚡", label = "Навыки", onClick = { onNavigate(Routes.SKILLS) })
            Spacer(Modifier.height(8.dp))
            SidebarNavButton(icon = "⚙️", label = "Настройки", onClick = { onNavigate(Routes.SETTINGS) })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // ---------- Список контекстов ----------
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "КОНТЕКСТЫ ЗАДАЧ",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
            )
            TextButton(onClick = {
                viewModel.createChat()
                onCloseDrawer()
            }) {
                Text("+ Новый чат", fontSize = 13.sp)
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
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
        }

        // ---------- Footer: агенты (сворачиваемый, collapsed по умолчанию) ----------
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { agentsExpanded = !agentsExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "АГЕНТЫ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (agentsExpanded) "▾" else "▸",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (agentsExpanded) {
                Spacer(Modifier.height(6.dp))
                agents.forEach { agent ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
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
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = agent.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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

/** Строка-ссылка навигации в шапке drawer'а (web Sidebar.tsx: a[href="#/…"]). */
@Composable
private fun SidebarNavButton(icon: String, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        Text(text = label, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * Строка контекста (web Sidebar.tsx: кнопка выбора + индикатор архива + ⋮-меню).
 * Одиночный тап по текстовой зоне — выбор; двойной — inline-rename.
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
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .then(
                if (isActive) {
                    // Активный контекст: indigo bg/10 + рамка (спека задачи; web — bg-slate-800).
                    Modifier
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                } else Modifier
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
                .padding(start = 8.dp, end = 4.dp),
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
                    color = if (isActive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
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

        // ---------- Индикатор архива / ⋮-меню ----------
        when (archiveStatus?.state) {
            ArchiveState.QUEUED, ArchiveState.PREPARING -> CircularProgressIndicator(
                modifier = Modifier
                    .size(14.dp)
                    .padding(horizontal = 4.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            ArchiveState.READY -> TextButton(onClick = onDownloadArchive) {
                Text("⬇", fontSize = 13.sp, color = Emerald400)
            }

            ArchiveState.ERROR -> Text("⚠️", fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))

            null -> Unit
        }

        Box {
            IconButton(onClick = { menuOpen = true }) {
                Text("⋮", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("⬇️ Скачать архив") },
                    onClick = { menuOpen = false; onPrepareArchive() },
                )
                DropdownMenuItem(
                    text = { Text("🔍 Общий анализ") },
                    onClick = { menuOpen = false; onGeneralAnalysis() },
                )
                DropdownMenuItem(
                    text = { Text("🗑 Удалить", color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDeleteRequest() },
                )
            }
        }
    }
}