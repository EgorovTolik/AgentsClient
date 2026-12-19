package soft.eac.agentsclient.ui.learning

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.School
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.TrainingSessionDto
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.ui.chat.formatTime

/**
 * Экран обучения — список сессий обучения агента (зеркало web/src/LearningPage.tsx:
 * левая колонка «Сессии обучения», grouping по дням, kebab-меню Открыть/Переименовать/
 * Завершить/Удалить, «+ Новая сессия»). Детальный чат сессии — [LearningDetailScreen].
 *
 * Вход без agentId (drawer): выбор агента в exposed-dropdown; при наличии agentId из
 * маршрута — список сессий этого агента. Обновление списка по WS training_session_reopened
 * (сервер авто-переоткрывает завершённую сессию при новом сообщении — index.ts message-handler).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearningScreen(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
    /** agentId из маршрута training/{agentId}; null — экран с выбором агента. */
    initialAgentId: String? = null,
    /** Открыть детальную сессию (навигация владельца — AppRoot). */
    onOpenSession: (String) -> Unit = {},
    onBack: () -> Unit = {},
) {
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val sessions by viewModel.trainingSessions.collectAsStateWithLifecycle()
    val runnings by viewModel.runnings.collectAsStateWithLifecycle()

    // Выбранный агент: из маршрута → первый из WS-списка (вход из drawer).
    var agentId by rememberSaveable { mutableStateOf(initialAgentId ?: agents.firstOrNull()?.id) }
    LaunchedEffect(agents) {
        if (agentId == null) agents.firstOrNull()?.let { agentId = it.id }
    }
    val currentAgentName = agents.firstOrNull { it.id == agentId }?.name

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun toast(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    // Смена агента → перечитать список; training_session_reopened → то же (web loadSessions).
    LaunchedEffect(agentId) {
        val id = agentId ?: return@LaunchedEffect
        coroutineScope {
            launch {
                val res = runCatching { viewModel.refreshTrainingSessions(id) }
                res.onFailure { toast(describeError(it)) }
            }
            launch {
                viewModel.trainingReopened.collect {
                    runCatching { viewModel.refreshTrainingSessions(id) }.let { /* тишина: повторная ошибка не нужна */ }
                }
            }
        }
    }

    // Диалоги: переименование + подтверждение удаления.
    var renameTarget by remember { mutableStateOf<TrainingSessionDto?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<TrainingSessionDto?>(null) }

    fun createSession() {
        val id = agentId ?: return
        scope.launch {
            runCatching { viewModel.createTrainingSession(id) }
                .onSuccess { created -> onOpenSession(created.id) }
                // 409: «агент сейчас работает» / «уже есть обучающая сессия» (training.ts).
                .onFailure { toast(describeError(it)) }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.School,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Column {
                            Text(
                                text = currentAgentName?.let { "Обучение: $it" } ?: "Обучение",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                            )
                            Text(
                                text = "Сессии обучения (${sessions.size})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgentDropdown(
                        agents = agents.map { it.id to it.name },
                        selectedId = agentId,
                        onSelect = { agentId = it },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = ::createSession, enabled = agentId != null) {
                        // material3 1.4.0: иконка кнопки — через RowScope-контент (leadingIcon нет).
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Создать сессию")
                    }
                }
            }
        },
    ) { innerPadding ->
        if (agents.isEmpty() && agentId == null) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Text(
                    text = "Загрузка агентов…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (sessions.isEmpty()) {
            // Пустое состояние (web LearningPage: «У агента пока нет обучающих сессий»).
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("У агента пока нет обучающих сессий", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Создайте первую сессию, чтобы начать обучение через диалог",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val groups = remember(sessions) { groupSessionsByDay(sessions) }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                groups.forEach { group ->
                    item(key = "day-${group.sessions.first().id}") {
                        Text(
                            text = group.dayLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(group.sessions, key = { it.id }) { session ->
                        SessionRow(
                            session = session,
                            isRunning = runnings.containsKey(session.id),
                            onOpen = { onOpenSession(session.id) },
                            onRename = {
                                renameTarget = session
                                renameText = session.name
                            },
                            onComplete = {
                                scope.launch {
                                    runCatching { viewModel.completeTrainingSession(session.id) }
                                        .onFailure { toast(describeError(it)) }
                                }
                            },
                            onDeleteRequest = { deleteTarget = session },
                        )
                    }
                }
            }
        }
    }

    // Диалог переименования (web: inline-rename по двойному клику; Android — диалог).
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Переименовать сессию") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = renameText.trim()
                        val id = target.id
                        renameTarget = null
                        if (name.isNotEmpty()) {
                            scope.launch {
                                runCatching { viewModel.renameTrainingSession(id, name) }
                                    .onFailure { toast(describeError(it)) }
                            }
                        }
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Отмена") } },
        )
    }

    // Подтверждение удаления (web: confirm «Удалить сессию? История будет удалена.»).
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить сессию?") },
            text = { Text("Удалить сессию «${defaultSessionName(target)}»? История будет удалена.") },
            confirmButton = {
                TextButton(onClick = {
                    val id = target.id
                    deleteTarget = null
                    scope.launch {
                        runCatching { viewModel.deleteTrainingSession(id) }
                            .onFailure { toast(describeError(it)) }
                    }
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Отмена") } },
        )
    }
}

/** Dropdown выбора агента (вход из drawer без agentId в маршруте). */
@Composable
private fun AgentDropdown(
    agents: List<Pair<String, String>>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = agents.firstOrNull { it.first == selectedId }?.second ?: "Агент…"
    Box(modifier = modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(label, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            agents.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = { expanded = false; onSelect(id) },
                )
            }
        }
    }
}

/**
 * Строка сессии обучения (web LearningPage.tsx строка списка): CheckCircle-иконка завершённой,
 * имя (дефолт — «Сессия dd.MM.yy HH:mm»), время создания, пульс-точка запущенного
 * агента; тап по строке — открыть; MoreVert-меню: Переименовать / Завершить / Удалить.
 */
@Composable
private fun SessionRow(
    session: TrainingSessionDto,
    isRunning: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onComplete: () -> Unit,
    onDeleteRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            // ListItem-минимум 56dp (tap-target ≥48dp).
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onOpen)
                .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (session.completed) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = "Завершена",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = defaultSessionName(session),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatTime(session.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (session.completed) {
                    Text(
                        text = " · завершена",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
                if (isRunning) {
                    Text(
                        text = " · агент работает",
                        style = MaterialTheme.typography.labelSmall,
                        color = soft.eac.agentsclient.ui.theme.LocalSemanticColors.current.run,
                    )
                }
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "Действия сессии",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Открыть") },
                    leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                    onClick = { menuOpen = false; onOpen() },
                )
                DropdownMenuItem(
                    text = { Text("Переименовать") },
                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    onClick = { menuOpen = false; onRename() },
                )
                if (!session.completed) {
                    DropdownMenuItem(
                        text = { Text("Завершить") },
                        leadingIcon = { Icon(Icons.Filled.Check, contentDescription = null) },
                        onClick = { menuOpen = false; onComplete() },
                    )
                }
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
