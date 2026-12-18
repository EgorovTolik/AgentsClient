package soft.eac.agentsclient.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import android.content.ClipData
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.repo.DECISION_TEXTS
import soft.eac.agentsclient.data.repo.PlanUtils
import soft.eac.agentsclient.data.repo.RecoveryEntry
import soft.eac.agentsclient.data.repo.RecoveryEventType
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.Attachment
import soft.eac.agentsclient.domain.SentState
import soft.eac.agentsclient.ui.chat.rows.ChatRow
import soft.eac.agentsclient.ui.chat.rows.buildChatRows
import soft.eac.agentsclient.ui.plans.PlanEditorModal
import soft.eac.agentsclient.ui.plans.PlanStatusBadge
import soft.eac.agentsclient.ui.skills.SkillSelection
import soft.eac.agentsclient.ui.theme.LocalSemanticColors

/**
 * Экран чата: хедер с именем контекста и управлением запуском, список строк
 * ([buildChatRows] + MessageRow из ui/chat/MessageRow.kt, ⋮-меню в обёртке), панель [InputArea],
 * amber handoff-pending и sky chain_waiting баннеры, snackbar-тосты (composer/offline/errors/
 * notifications), 🔄-бейдж → модалка истории восстановлений; ☰ открывает drawer
 * (owner — [soft.eac.agentsclient.ui.AppRoot]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
    /** ☰ в топбаре: открыть navigation-drawer (владелец — AppRoot). */
    onMenuClick: () -> Unit = {},
) {
    val activeCtx by viewModel.activeCtx.collectAsStateWithLifecycle()
    val activeCtxId by viewModel.activeCtxId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val runnings by viewModel.runnings.collectAsStateWithLifecycle()
    val waitingAgents by viewModel.waitingAgents.collectAsStateWithLifecycle()
    val pendingHandoff by viewModel.pendingHandoff.collectAsStateWithLifecycle()
    val recoveryCounts by viewModel.recoveryCounts.collectAsStateWithLifecycle()
    val recoveryHistories by viewModel.recoveryHistories.collectAsStateWithLifecycle()
    val plans by viewModel.plans.collectAsStateWithLifecycle()
    val sentState by viewModel.sentState.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val appliedSkills by viewModel.appliedSkills.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    var inputText by rememberSaveable { mutableStateOf("") }
    // Вложения не сериализуем (base64 большой) — живёт до перезапуска активити.
    var attachments by remember { mutableStateOf<List<Attachment>>(emptyList()) }
    // Выбор навыков для следующего сообщения (WP-4.2): применяется перед отправкой, сбрасывается после успеха.
    val skillSelection = remember { SkillSelection() }
    val selectedSkillIds by skillSelection.selected.collectAsStateWithLifecycle()

    // Строки рендера + ⋮-меню (web ChatCore/MessageRow: Копировать / Удалить историю).
    val rows = remember(messages) { buildChatRows(messages) }
    val snackbarHostState = remember { SnackbarHostState() }
    // Индекс raw-сообщения для confirm-dialog truncate_history (null — диалог закрыт).
    var truncateTarget by remember { mutableStateOf<Int?>(null) }
    // Модалка истории восстановлений цепочки (🔄-бейдж в топбаре).
    var showRecoveryHistory by remember { mutableStateOf(false) }
    // Модалка редактора плана (📋-бейдж в топбаре; PlanEditorModal.tsx).
    var showPlanEditor by remember { mutableStateOf(false) }

    val nameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "—")
    }
    val runningAgentId = activeCtxId?.let { runnings[it] }
    val recoveryCount = activeCtxId?.let { recoveryCounts[it] } ?: 0
    val chainWaitingAgentId = activeCtxId?.let { waitingAgents[it] }
    // Активный план контекста (PlansRepo); бейдж рендерится только при наличии шагов —
    // условие `planProgress &&` в ChatHeader.tsx (planProgressOf == null без шагов).
    val activePlan: Plan? = activeCtxId?.let { plans[it] }
    val hasPlanSteps = activePlan?.let { PlanUtils.planProgressOf(it) } != null

    // Тосты композера (offline/evictedOlder/watchdog) + ошибки WS + уведомления агента → Snackbar.
    // Sticky-уведомления — без таймера, до тапа по «OK» (web notify(text, { sticky })).
    LaunchedEffect(Unit) {
        coroutineScope {
            launch { viewModel.notices.collect { snackbarHostState.showSnackbar(it) } }
            launch { viewModel.errors.collect { snackbarHostState.showSnackbar(it) } }
            launch {
                viewModel.notifications.collect { n ->
                    if (n.sticky) {
                        snackbarHostState.showSnackbar(
                            message = n.text,
                            actionLabel = "OK",
                            duration = SnackbarDuration.Indefinite,
                        )
                    } else {
                        snackbarHostState.showSnackbar(n.text)
                    }
                }
            }
        }
    }

    // «У дна» с порогом 60dp — авто-скролл и кнопка «к последнему сообщению».
    val bottomThresholdPx = with(LocalDensity.current) { 60.dp.toPx() }
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) {
                true
            } else {
                val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
                !listState.canScrollForward ||
                    (last.index == info.totalItemsCount - 1 &&
                        info.viewportEndOffset - (last.offset + last.size) <= bottomThresholdPx)
            }
        }
    }

    // Авто-скролл к дну при новых строках, если пользователь у дна.
    LaunchedEffect(rows.size, isNearBottom) {
        if (isNearBottom && rows.isNotEmpty()) {
            listState.animateScrollToItem(rows.lastIndex)
        }
    }

    val clipboard = LocalClipboard.current

    suspend fun copyRowText(row: ChatRow) {
        val text = when (row) {
            is ChatRow.UserRow -> row.msg.text
            is ChatRow.AssistantRow -> row.msg.text
            is ChatRow.ThinkingGroup -> row.entries.joinToString("\n\n") { it.thinkingText }
            is ChatRow.SystemPill -> row.text
        }
        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
    }

    fun toast(message: String) {
        listScope.launch { snackbarHostState.showSnackbar(message) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                navigationIcon = {
                    // ☰ — navigation-drawer со списком контекстов (владелец — AppRoot).
                    IconButton(onClick = onMenuClick) {
                        Text("☰", style = MaterialTheme.typography.titleMedium)
                    }
                },
                title = {
                    Column {
                        Text(
                            text = activeCtx?.name ?: "Чат не выбран",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        runningAgentId?.let { agentId ->
                            RunningIndicator(agentName = nameOf(agentId))
                        }
                    }
                },
                actions = {
                    if (activePlan != null && hasPlanSteps) {
                        // 📋-бейдж плана между именем контекста и 🔄 (ChatHeader.tsx).
                        PlanStatusBadge(
                            plan = activePlan,
                            onClick = { showPlanEditor = true },
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    }
                    if (recoveryCount > 0) {
                        // 🔄-бейдж кликабелен → модалка истории восстановлений (RecoveryHistoryModal.tsx).
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .clickable { showRecoveryHistory = true },
                        ) {
                            Text(
                                text = "🔄 $recoveryCount",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    if (runningAgentId != null) {
                        Button(onClick = viewModel::abortCurrentRun) {
                            Text("■ Остановить")
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    InputArea(
                        input = inputText,
                        onInputChange = { inputText = it },
                        attachments = attachments,
                        onAddAttachments = { attachments = attachments + it },
                        onRemoveAttachment = { i -> attachments = attachments.toMutableList().also { it.removeAt(i) } },
                        sentPending = sentState == SentState.SENT_PENDING,
                        enabled = activeCtxId != null,
                        skills = skills,
                        appliedSkills = appliedSkills,
                        selectedSkillIds = selectedSkillIds,
                        onToggleSkill = { id -> skillSelection.toggle(id) },
                        onRemoveSkill = { id -> skillSelection.remove(id) },
                        onSend = {
                            // Чистим поле/вложения только если сообщение реально dispatch'нуто (guard VM).
                            if (sendWithSkills(viewModel, skillSelection, inputText, attachments)) {
                                inputText = ""
                                attachments = emptyList()
                            }
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rows) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            MessageRow(
                                row = row,
                                agentName = nameOf,
                                onToast = ::toast,
                            )
                        }
                        if (row !is ChatRow.SystemPill) {
                            RowMenuButton(
                                onCopy = { listScope.launch { copyRowText(row) } },
                                onTruncate = { truncateTarget = row.msgIndex },
                            )
                        }
                    }
                }
            }

            if (messages.isEmpty() && activeCtxId != null) {
                Text(
                    text = "Пустой контекст — напишите первое сообщение",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            if (!isNearBottom && rows.isNotEmpty()) {
                Button(
                    onClick = { listScope.launch { listState.animateScrollToItem(rows.lastIndex) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                ) {
                    Text("↓ к последнему")
                }
            }

            // Баннеры поверх контента (handoff pending — amber; chain_waiting — sky).
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pendingHandoff?.let { handoff ->
                    HandoffPendingBanner(
                        handoff = handoff,
                        nameOf = nameOf,
                        onCancel = {
                            viewModel.cancelPendingHandoff()
                            toast("Передача отменяется")
                        },
                    )
                }
                chainWaitingAgentId?.let { agentId ->
                    ChainWaitingBanner(agentName = nameOf(agentId))
                }
            }
        }
    }

    // Модалка истории восстановлений цепочки (клик по 🔄-бейджу; RecoveryHistoryModal.tsx).
    if (showRecoveryHistory && activeCtxId != null) {
        RecoveryHistoryDialog(
            entries = recoveryHistories[activeCtxId] ?: emptyList(),
            nameOf = nameOf,
            onDismiss = { showRecoveryHistory = false },
        )
    }

    // Редактор плана (клик по 📋-бейджу; PlanEditorModal.tsx). План берётся из состояния —
    // при план_deleted/plan_updated модалка отработает на актуальном снимке.
    if (showPlanEditor) {
        PlanEditorModal(
            plan = activePlan,
            onClose = { showPlanEditor = false },
            onStatusChange = { stepId, status -> viewModel.setStepStatus(stepId, status) },
            onCreateClick = { toast("Создание плана — скоро") },
        )
    }

    // Confirm-dialog «Удалить историю начиная с этого сообщения?» (web ChatComponent handleTruncate).
    truncateTarget?.let { idx ->
        AlertDialog(
            onDismissRequest = { truncateTarget = null },
            title = { Text("Удалить историю?") },
            text = { Text("Удалить историю начиная с этого сообщения? Хвост будет удалён включительно.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.truncateHistory(idx)
                    truncateTarget = null
                }) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { truncateTarget = null }) { Text("Отмена") }
            },
        )
    }
}

// ============ Рендер строк ============

/**
 * ⋮-меню строки (web MessageRow.tsx MessageMenu): Копировать / Удалить историю
 * с этой строки. Рендер самой строки — [MessageRow] из ui/chat/MessageRow.kt;
 * меню держим здесь в обёртке вокруг него.
 */
@Composable
private fun RowMenuButton(
    onCopy: () -> Unit,
    onTruncate: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menuOpen = true }) {
            Text("⋮", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(text = { Text("Копировать") }, onClick = { menuOpen = false; onCopy() })
            DropdownMenuItem(
                text = { Text("Удалить историю с этой строки", color = MaterialTheme.colorScheme.error) },
                onClick = { menuOpen = false; onTruncate() },
            )
        }
    }
}

/** Emerald-пульс «<агент> работает…» (web: pulse dot при running). */
@Composable
private fun RunningIndicator(agentName: String) {
    val transition = rememberInfiniteTransition(label = "runPulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .graphicsLayer { this.alpha = alpha }
                .background(LocalSemanticColors.current.run, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "$agentName работает…",
            style = MaterialTheme.typography.labelSmall,
            color = LocalSemanticColors.current.run,
        )
    }
}

/** Amber-баннер подтверждаемой передачи (handoff_pending) с кнопкой отмены. */
@Composable
private fun HandoffPendingBanner(
    handoff: Handoff,
    nameOf: (String?) -> String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = LocalSemanticColors.current.warnContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "⏳ Передача ${nameOf(handoff.from)} → ${nameOf(handoff.to)}: ${handoff.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = LocalSemanticColors.current.warn,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCancel) {
                Text("✕ Отменить", color = LocalSemanticColors.current.warn)
            }
        }
    }
}

/**
 * Модалка истории восстановлений цепочки (зеркало RecoveryHistoryModal.tsx, компактный
 * список вместо таблицы): время + текст события по RecoveryEntry из RecoveryRepo.
 */
@Composable
private fun RecoveryHistoryDialog(
    entries: List<RecoveryEntry>,
    nameOf: (String?) -> String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("История восстановлений цепочки") },
        text = {
            if (entries.isEmpty()) {
                Text(
                    text = "Восстановлений не было",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier.height(360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    entries.forEach { entry ->
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = formatClock(entry.ts),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = recoveryEntryText(entry, nameOf),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}

/** Текст записи журнала восстановления (иконка + событие + детали; RecoveryHistoryModal.tsx). */
private fun recoveryEntryText(entry: RecoveryEntry, nameOf: (String?) -> String): String = when (entry.event) {
    RecoveryEventType.STARTED -> buildString {
        append("⚠️ Восстановление #${entry.attempt ?: "?"}")
        append(": цепочка прервалась (${nameOf(entry.brokenAgent)})")
        if (entry.attempt != null && entry.maxAttempts != null) {
            append(", попытка ${entry.attempt}/${entry.maxAttempts}")
        }
    }

    RecoveryEventType.DECISION -> buildString {
        append("🔄 Решение: ${entry.decision?.let { DECISION_TEXTS[it] } ?: entry.decision ?: "—"}")
        entry.targetAgent?.let { append(" → ${nameOf(it)}") }
    }

    RecoveryEventType.COMPLETED -> if (entry.success == true) {
        "✅ Восстановление завершено успешно"
    } else {
        "❌ Восстановление не удалось: ${entry.reason ?: "лимит исчерпан"}"
    }
}

/** Sky-баннер «цепочка ждёт» (chain_waiting): агент занят в другом чате. */
@Composable
private fun ChainWaitingBanner(
    agentName: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = LocalSemanticColors.current.infoContainer,
    ) {
        Text(
            text = "⏸ Агент $agentName занят в другом чате — цепочка ждёт",
            style = MaterialTheme.typography.bodySmall,
            color = LocalSemanticColors.current.info,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
// ============ Отправка с навыками (WP-4.2) ============

/**
 * Отправка сообщения с выбранными навыками: apply_skills ПЕРЕД message (web apply_skills — мгновенно
 * при кнопке «Применить»; Android применяет выбор перед отправкой сообщения — сервер инжектит навыки
 * в промпт агента при его следующем запуске). При успешной отправке выбор сбрасывается; при отказе
 * (пустое сообщение / нет активного контекста) — сохраняется для повторной попытки.
 *
 * @return true — сообщение dispatched (вызывающий чистит поле/вложения).
 */
internal fun sendWithSkills(
    viewModel: AppViewModel,
    selection: SkillSelection,
    text: String,
    attachments: List<Attachment>,
): Boolean {
    // Guard как в VM sendText: без текста и вложений сообщение не отправится — не применяем навыки напрасно.
    if (text.trim().isEmpty() && attachments.isEmpty()) return false
    val ids = selection.current.toList()
    if (ids.isNotEmpty()) viewModel.applySkills(ids)
    return if (viewModel.sendText(text, attachments)) {
        selection.clear()
        true
    } else {
        false
    }
}
