package soft.eac.agentsclient.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.ChatRole
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.SentState
import soft.eac.agentsclient.ui.theme.LocalSemanticColors

/**
 * Каркас чата (WP-2б): хедер с именем контекста и управлением запуском, список сообщений
 * временными строками (tempRow; полноценные MessageRow из packages rows — волна 2), input-панель,
 * amber handoff-pending и sky chain_waiting баннеры. Sidebar/drawer — волна 3.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
) {
    val activeCtx by viewModel.activeCtx.collectAsStateWithLifecycle()
    val activeCtxId by viewModel.activeCtxId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val runnings by viewModel.runnings.collectAsStateWithLifecycle()
    val waitingAgents by viewModel.waitingAgents.collectAsStateWithLifecycle()
    val pendingHandoff by viewModel.pendingHandoff.collectAsStateWithLifecycle()
    val recoveryCounts by viewModel.recoveryCounts.collectAsStateWithLifecycle()
    val sentState by viewModel.sentState.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    var inputText by rememberSaveable { mutableStateOf("") }

    val nameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "—")
    }
    val runningAgentId = activeCtxId?.let { runnings[it] }
    val recoveryCount = activeCtxId?.let { recoveryCounts[it] } ?: 0
    val chainWaitingAgentId = activeCtxId?.let { waitingAgents[it] }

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

    // Авто-скролл к дну при новых сообщениях, если пользователь у дна.
    LaunchedEffect(messages.size, isNearBottom) {
        if (isNearBottom && messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                navigationIcon = {
                    // ☰ — drawer/sidebar подключим в волне 3.
                    IconButton(onClick = { /* TODO(wave 3): открыть drawer контекстов */ }) {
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
                    if (recoveryCount > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.padding(end = 4.dp),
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Сообщение…") },
                        enabled = activeCtxId != null,
                        maxLines = 4,
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            viewModel.sendText(inputText)
                            inputText = ""
                        },
                        enabled = activeCtxId != null && inputText.isNotBlank(),
                    ) {
                        Text("➤", fontSize = 20.sp)
                    }
                }
                if (sentState == SentState.SENT) {
                    Text(
                        text = "Отправлено…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                    )
                }
            }
        },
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
                items(messages.size) { i ->
                    TempMessageRow(messages[i])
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

            if (!isNearBottom && messages.isNotEmpty()) {
                Button(
                    onClick = { listScope.launch { listState.animateScrollToItem(messages.lastIndex) } },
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
                        onCancel = viewModel::cancelPendingHandoff,
                    )
                }
                chainWaitingAgentId?.let { agentId ->
                    ChainWaitingBanner(agentName = nameOf(agentId))
                }
            }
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

/**
 * ВРЕМЕННЫЙ рендер сообщения (волна 2 заменит на rows/MessageRow из параллельной работы):
 * ролевая эмодзи-префикса [U]/[A]/[S] (+ [💭] для thinking) и agentId.
 */
@Composable
private fun TempMessageRow(msg: ChatMessage, modifier: Modifier = Modifier) {
    val semantic = LocalSemanticColors.current
    val prefix = when (msg.role) {
        ChatRole.USER -> "[U]"
        ChatRole.ASSISTANT -> "[A]"
        ChatRole.SYSTEM -> "[S]"
    }
    val agentTag = msg.agentId?.let { " $it" } ?: ""
    Column(modifier.fillMaxWidth()) {
        if (!msg.thinking.isNullOrBlank()) {
            Text(
                text = "[💭]$agentTag ${msg.thinking}",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.thinking,
            )
            Spacer(Modifier.height(2.dp))
        }
        Text(
            text = "$prefix$agentTag  ${msg.text}",
            style = MaterialTheme.typography.bodyMedium,
            color = when (msg.role) {
                ChatRole.SYSTEM -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurface
            },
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
                Text("Отменить", color = LocalSemanticColors.current.warn)
            }
        }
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