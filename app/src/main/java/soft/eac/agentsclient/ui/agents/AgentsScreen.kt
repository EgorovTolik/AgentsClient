package soft.eac.agentsclient.ui.agents

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.AgentDetail
import soft.eac.agentsclient.data.model.AgentInfo
import soft.eac.agentsclient.data.model.ToolGroupsResponse
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.domain.AgentFormState
import soft.eac.agentsclient.domain.AgentPatchBuilder
import soft.eac.agentsclient.domain.AppViewModel

/**
 * Экран «Редактор агентов» (#/agents; зеркало web/src/AgentEditor.tsx).
 *
 * Слева — список агентов (store.agents, обновляется серверным WS-событием agents); справа —
 * detail-форма ([AgentFormPane]). Save = dirty-diff PUT через [AppViewModel.saveAgentPatch]
 * (updateAgentRaw), success → тост «Агент сохранён» + rebaseline формы. Уход при dirty
 * (назад / смена агента) — confirm-диалог (зеркало useDirtyFormGuard).
 *
 * Узкие экраны: список/fullscreen-переключение; возврат к списку — стрелка-back в detail и
 * системный back (BackHandler); широкие — Row list|form.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentsScreen(
    viewModel: AppViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }

    // Как web AgentEditor: первый агент выбирается автоматически после загрузки списка.
    LaunchedEffect(agents) {
        if (selectedId == null) agents.firstOrNull()?.let { selectedId = it.id }
    }

    // ---------- Detail выбранного агента (загрузка/ошибка/retry) ----------

    var original by remember(selectedId) { mutableStateOf<AgentDetail?>(null) }
    var form by remember(selectedId) { mutableStateOf<AgentFormState?>(null) }
    var loadError by remember(selectedId) { mutableStateOf<String?>(null) }
    var retryTick by remember(selectedId) { mutableStateOf(0) }

    LaunchedEffect(selectedId, retryTick) {
        val id = selectedId ?: return@LaunchedEffect
        runCatching { viewModel.agentDetail(id) }
            .onSuccess { detail ->
                original = detail
                form = AgentFormState.from(detail)
                loadError = null
            }
            .onFailure { loadError = describeError(it) }
    }

    // Pi-инструменты — лениво при первом входе на экран (кэш в VM; секция просто пустеет при ошибке).
    LaunchedEffect(Unit) { viewModel.ensureTools() }
    val tools by viewModel.tools.collectAsStateWithLifecycle()

    // ---------- Узкий экран: список / fullscreen-форма ----------
    // Состояние поднято в тело экрана, чтобы единая шапка знала, что показано
    // (список → «Редактор агентов»; detail → имя агента) и куда ведёт стрелка-back.
    var mobileShowList by rememberSaveable { mutableStateOf(true) }

    // ---------- Save + dirty-guard ----------

    val orig = original
    val frm = form
    val dirty = frm != null && orig != null && AgentPatchBuilder.isDirty(frm, orig)

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var saving by remember { mutableStateOf(false) }

    fun toast(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val save: () -> Unit = {
        val f = form
        val o = original
        if (f != null && o != null && dirty && !saving) {
            saving = true
            scope.launch {
                runCatching { viewModel.saveAgentPatch(f.id, AgentPatchBuilder.build(f, o)) }
                    .onSuccess {
                        // Rebaseline: форма становится «эталонной». Список агентов обновится сам —
                        // сервер после PUT шлёт WS-событие agents (agents.ts registry.reload+broadcast).
                        original = f.toDetail()
                        toast("Агент сохранён")
                    }
                    .onFailure { toast(describeError(it)) }
                saving = false
            }
        }
    }

    // confirm при уходе с несохранёнными изменениями (зеркало useDirtyFormGuard.DEFAULT_CONFIRM_TEXT).
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guard(action: () -> Unit) {
        if (dirty) pendingAction = action else action()
    }

    BackHandler { guard(onBack) }

    // Контейнер с constraint-шириной поднимает «wide» до шапки (title/navigate по режиму).
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val wide = maxWidth >= 720.dp
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            // На узком экране с открытым detail шапка показывает имя агента, а стрелка-back
            // возвращает к списку (зеркало web drawer-кнопки «Агенты»); иначе — экран и onBack.
            val narrowDetail = !wide && frm != null && !mobileShowList
            TopAppBar(
                title = {
                    Text(
                        text = if (narrowDetail) {
                            frm.name.ifBlank { frm.id }.ifBlank { "Агент" }
                        } else {
                            "Редактор агентов"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        // Узкий detail → к списку, но через dirty-guard: несохранённые правки
                        // не теряются молча (ревью 19 дек, B-M1).
                        if (narrowDetail) guard { mobileShowList = true } else guard(onBack)
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (narrowDetail) "Назад к списку агентов" else "Назад",
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = save,
                        // dirty уже включает «форма загружена» (frm/orig != null)
                        enabled = dirty && !saving,
                    ) { Text(if (saving) "Сохранение…" else "Сохранить") }
                },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                wide -> Row(Modifier.fillMaxSize()) {
                    AgentListPane(
                        agents = agents,
                        selectedId = selectedId,
                        onSelect = { id -> if (id != selectedId) guard { selectedId = id } },
                        modifier = Modifier.width(280.dp),
                    )
                    VerticalDividerThin()
                    AgentDetailPane(
                        form = frm,
                        original = orig,
                        loadError = loadError,
                        onRetry = { retryTick++ },
                        tools = tools,
                        onReloadTools = { scope.launch { viewModel.reloadTools() } },
                        saving = saving,
                        onSave = save,
                        dirty = dirty,
                        onFormChange = { form = it },
                        modifier = Modifier.weight(1f),
                    )
                }

                mobileShowList || frm == null -> AgentListPane(
                    agents = agents,
                    selectedId = selectedId,
                    // Узкий экран: выбор агента открывает detail (mobileShowList = false);
                    // dirty-guard общий — подтверждение «Уйти» тоже откроет форму.
                    onSelect = { id ->
                        guard {
                            if (id != selectedId) selectedId = id
                            mobileShowList = false
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                else -> Column(Modifier.fillMaxSize()) {
                    // Системный back при открытом detail возвращает к списку (perennial back-паттерн);
                    // тоже через dirty-guard (ревью 19 дек).
                    BackHandler(enabled = !mobileShowList) { guard { mobileShowList = true } }
                    AgentDetailPane(
                        form = frm,
                        original = orig,
                        loadError = loadError,
                        onRetry = { retryTick++ },
                        tools = tools,
                        onReloadTools = { scope.launch { viewModel.reloadTools() } },
                        saving = saving,
                        onSave = save,
                        dirty = dirty,
                        onFormChange = { form = it },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    } // BoxWithConstraints (constraint-ширина для шапки)

    // Диалог «Есть несохранённые изменения» (уход назад или смена агента при dirty).
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Несохранённые изменения") },
            text = {
                Text(
                    "Если вы уйдёте сейчас, внесённые данные будут потеряны.\n\nПродолжить?"
                )
            },
            confirmButton = {
                TextButton(onClick = { pendingAction = null; action() }) { Text("Уйти") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("Отмена") }
            },
        )
    }
}

// ---------- Список агентов ----------

@Composable
private fun AgentListPane(
    agents: List<AgentInfo>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            text = "Агенты (${agents.size})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        HorizontalDivider()
        if (agents.isEmpty()) {
            Text(
                text = "Загрузка списка агентов…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(agents, key = { it.id }) { agent ->
                    val selected = agent.id == selectedId
                    // ListItem-строка: min 64dp, leading SmartToy в container-круге (M3-list pattern).
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable { onSelect(agent.id) }
                            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.background)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AgentAvatar(selected = selected)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = agent.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!agent.description.isNullOrBlank()) {
                                Text(
                                    text = agent.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = agent.id,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Leading-иконка строки агента: SmartToy в container-круге (primaryContainer при selected). */
@Composable
private fun AgentAvatar(selected: Boolean, icon: ImageVector = Icons.Filled.SmartToy) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Тонкий вертикальный разделитель list|form (wide-layout). */
@Composable
private fun VerticalDividerThin() {
    Box(
        Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

// ---------- Правая панель: загрузка/ошибка + делегирование формы ----------

@Composable
private fun AgentDetailPane(
    form: AgentFormState?,
    original: AgentDetail?,
    loadError: String?,
    onRetry: () -> Unit,
    tools: ToolGroupsResponse?,
    onReloadTools: () -> Unit,
    saving: Boolean,
    onSave: () -> Unit,
    dirty: Boolean,
    onFormChange: (AgentFormState) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        when {
            form == null && original == null && loadError != null -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = loadError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onRetry) { Text("Повторить") }
                }
            }

            form == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            else -> AgentFormPane(
                form = form,
                original = original!!,
                tools = tools,
                onReloadTools = onReloadTools,
                saving = saving,
                onSave = onSave,
                dirty = dirty,
                onFormChange = onFormChange,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
